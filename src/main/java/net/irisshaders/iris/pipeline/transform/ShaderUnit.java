package net.irisshaders.iris.pipeline.transform;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.grammar.GLSLPreParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One parsed shader stage: the TauMC {@link Transformer} plus the things
 * glsl-transformation-lib does not track itself (the #version, the storage
 * keywords, and extra directives that have to be printed ahead of the code).
 *
 * Logging:
 *  - Always on: a warning for any legacy builtin still present in a patched stage.
 *    This is the check that catches a rewrite that was skipped.
 *  - With -Diris.transformDebug=true: a warning for each operation that changed
 *    nothing, an error for each snippet TauMC refuses, and the patched stage is
 *    written to patched_shaders/ in the working directory.
 */
public final class ShaderUnit {
	private static final Logger LOGGER = LogManager.getLogger("IrisTransform");

	/** Enables the per-operation checks and the patched_shaders/ dump. */
	public static final boolean DEBUG = Boolean.getBoolean("iris.transformDebug");

	/** The lowest version a transformed stage is printed as. */
	private static final int MIN_OUTPUT_VERSION = 330;

	private static final Pattern VERSION = Pattern
			.compile("#\\s*version\\s+(\\d+)(?:[ \\t]+(core|compatibility|es))?");

	/**
	 * Legacy names that must not survive a transform. Finding one in a patched
	 * stage means a rewrite was skipped or did nothing. ftransform is excluded
	 * when a pack defines its own function with that name.
	 */
	private static final Pattern LEGACY_BUILTIN = Pattern.compile(
			"\\b(gl_Vertex|gl_Normal|gl_Color|gl_MultiTexCoord[0-7]|gl_ModelViewMatrix"
					+ "|gl_ModelViewMatrixInverse|gl_ProjectionMatrix|gl_ProjectionMatrixInverse"
					+ "|gl_ModelViewProjectionMatrix|gl_NormalMatrix|gl_TextureMatrix|gl_FragData"
					+ "|gl_FragColor|texture2D|attribute|varying)\\b");

	public final String source;
	public final Transformer t;
	public final int version;
	/** "core", "compatibility", "es" or null when not specified. */
	public final String profile;

	private final ShaderParser.ParsedShader parsed;
	private final List<String> extraDirectives = new ArrayList<>();

	/** Stage the unit is patched as; null until {@link #setStage} is called. */
	private PatchShaderType stage;

	private ShaderUnit(String source, ShaderParser.ParsedShader parsed, int version, String profile) {
		this.source = source;
		this.parsed = parsed;
		this.t = new Transformer(parsed.full());
		this.version = version;
		this.profile = profile;
	}

	public static ShaderUnit parse(String source) {
		Matcher matcher = VERSION.matcher(source);
		if (!matcher.find()) {
			throw new IllegalArgumentException(
					"No #version directive found in source code! See debugging.md for more information.");
		}
		int version = Integer.parseInt(matcher.group(1));
		String profile = matcher.group(2);

		ShaderParser.ParsedShader parsed = ShaderParser.parseShader(source);

		// Only #version, #extension and #pragma may still be present; everything
		// else has to have been preprocessed away already.
		for (GLSLPreParser.Compiler_directiveContext directive : parsed.pre().compiler_directive()) {
			if (directive.version_directive() == null
					&& directive.extension_directive() == null
					&& directive.pragma_directive() == null) {
				// child 0 is the specific directive, whose child 1 is its keyword
				throw new IllegalStateException("Unparsed preprocessor directives such as '#"
						+ directive.getChild(0).getChild(1).getText()
						+ "' may not be present at this stage of shader processing!");
			}
		}

		return new ShaderUnit(source, parsed, version, profile);
	}

	/**
	 * Records which stage this unit is patched as. Needed for the storage keywords:
	 * varying is out in the vertex stage and in everywhere else.
	 */
	public void setStage(PatchShaderType stage) {
		this.stage = stage;
	}

	/**
	 * Whether this unit is in (or effectively in) the core profile, as written in
	 * the source. Checked before any upgrade is printed.
	 */
	public boolean isCore() {
		return "core".equals(profile) || (profile == null && version >= 150);
	}

	/**
	 * Adds global declarations right before the first function, in the order they
	 * are given.
	 *
	 * This deliberately uses injectFunction and not injectVariable: injectVariable
	 * moves its anchor onto whatever it just inserted whenever that has a storage
	 * qualifier, so consecutive qualified declarations come out reversed, which
	 * breaks declarations that depend on each other.
	 */
	public void declare(String... declarations) {
		for (String declaration : declarations) {
			step("declare " + firstLine(declaration), () -> t.injectFunction(declaration));
		}
	}

	/** Inserts statements at the start of main(), keeping the given order. */
	public void prependMain(String... statements) {
		for (int i = statements.length - 1; i >= 0; i--) {
			String statement = statements[i];
			step("prependMain " + firstLine(statement), () -> t.prependMain(statement));
		}
	}

	/** Inserts statements at the end of main(), keeping the given order. */
	public void appendMain(String... statements) {
		for (String statement : statements) {
			step("appendMain " + firstLine(statement), () -> t.appendMain(statement));
		}
	}

	/** Renames an identifier. Only identifier tokens are renamed (see TauMC rename). */
	public void rename(String from, String to) {
		step("rename " + from + " -> " + to, () -> t.rename(from, to));
	}

	/** Replaces every use of an expression (e.g. a builtin) with other code. */
	public void replaceReferences(String name, String replacement) {
		step("replace " + name, () -> t.replaceExpression(name, replacement, GLSLParser::postfix_expression));
	}

	/**
	 * Replaces every use of an expression, parsing the match with the given rule.
	 */
	public void replaceReferences(String name, String replacement,
								  Function<GLSLParser, ? extends org.antlr.v4.runtime.ParserRuleContext> expressionType) {
		step("replace " + name, () -> t.replaceExpression(name, replacement, expressionType));
	}

	/** Prints an extra directive (e.g. an #extension) after the existing ones. */
	public void addDirective(String directive) {
		extraDirectives.add(directive);
	}

	public String print() {
		String preamble = upgradeVersion(ShaderPrinter.getFormattedShader(parsed.pre()));
		String body = upgradeStorageKeywords(ShaderPrinter.getFormattedShader(parsed.full()));

		StringBuilder out = new StringBuilder(preamble);
		if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
			out.append('\n');
		}
		for (String directive : extraDirectives) {
			out.append(directive).append('\n');
		}
		out.append(body);
		String result = out.toString();

		checkForLegacyBuiltins(result);
		if (DEBUG) {
			dump(result);
		}
		return result;
	}

	/**
	 * Warns about each legacy name that survived the transform, once per name. A
	 * compatibility name in a stage printed as 330 core can't compile, so this is
	 * almost always a rewrite that was skipped.
	 */
	private void checkForLegacyBuiltins(String printed) {
		Matcher matcher = LEGACY_BUILTIN.matcher(printed);
		List<String> found = new ArrayList<>();
		while (matcher.find()) {
			String name = matcher.group();
			if (!found.contains(name)) {
				found.add(name);
			}
		}
		if (!found.isEmpty()) {
			LOGGER.warn("[{}] legacy names still present after transform: {}", stageName(), found);
		}
	}

	/** Writes the patched stage so it can be read next to the original. */
	private void dump(String printed) {
		try {
			Path dir = Path.of("patched_shaders");
			Files.createDirectories(dir);
			String name = stageName() + "_" + Integer.toHexString(source.hashCode()) + ".glsl";
			Path file = dir.resolve(name);
			Files.writeString(file, printed, StandardCharsets.UTF_8);
			LOGGER.info("[{}] wrote patched stage to {}", stageName(), file.toAbsolutePath());
		} catch (IOException e) {
			LOGGER.error("[{}] could not write patched stage", stageName(), e);
		}
	}

	/**
	 * Runs one transform operation. With debugging on, compares the tree before
	 * and after to catch an operation that changed nothing, and logs a failed
	 * operation with the label so the bad snippet is visible.
	 */
	private void step(String label, Runnable operation) {
		String before = DEBUG ? ShaderPrinter.getFormattedShader(parsed.full()) : null;
		try {
			operation.run();
		} catch (RuntimeException e) {
			LOGGER.error("[{}] transform step failed: {}", stageName(), label, e);
			throw e;
		}
		if (DEBUG) {
			String after = ShaderPrinter.getFormattedShader(parsed.full());
			if (before.equals(after)) {
				LOGGER.warn("[{}] no-op: {} changed nothing", stageName(), label);
			}
		}
	}

	private String stageName() {
		return stage == null ? "unknown" : stage.name();
	}

	private static String firstLine(String code) {
		int newline = code.indexOf('\n');
		String line = newline < 0 ? code : code.substring(0, newline);
		return line.length() > 80 ? line.substring(0, 80) + "..." : line;
	}

	/**
	 * Rewrites the #version line to max(version, 330) core. The printed preamble
	 * holds the version line exactly once, so only its first match is replaced.
	 */
	private String upgradeVersion(String preamble) {
		Matcher matcher = VERSION.matcher(preamble);
		if (!matcher.find()) {
			return preamble;
		}
		String upgraded = "#version " + Math.max(version, MIN_OUTPUT_VERSION) + " core";
		return preamble.substring(0, matcher.start()) + upgraded + preamble.substring(matcher.end());
	}

	/**
	 * Rewrites the legacy storage keywords. TauMC's rename only matches identifier
	 * tokens, so renaming these keywords through the tree silently does nothing.
	 * GLSL reserves both words, so a whole-word replace in the printed code can't
	 * touch an identifier. attribute is only legal in the vertex stage and maps to
	 * in; varying is out in the vertex stage and in everywhere else.
	 */
	private String upgradeStorageKeywords(String code) {
		code = Pattern.compile("\\battribute\\b").matcher(code).replaceAll("in");
		if (stage != null) {
			String varying = stage == PatchShaderType.VERTEX ? "out" : "in";
			code = Pattern.compile("\\bvarying\\b").matcher(code).replaceAll(varying);
		} else if (Pattern.compile("\\bvarying\\b").matcher(code).find()) {
			LOGGER.warn("[unknown] varying present but the stage was never set, so it was not rewritten");
		}
		return code;
	}
}