package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.gl.shader.ShaderType;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Explicit locations for the stage interfaces (Vulkan conformance).
 *
 * Port of the douira-based LayoutTransformer onto TauMC. Only runs when
 * IrisLimits.VK_CONFORMANCE is set, so it is inactive in the OpenGL build.
 *
 * Declarations are read from the TauMC tree rather than the source text, because
 * earlier passes have already renamed attribute / varying to in / out and injected
 * declarations that exist only in the tree.
 *
 * Per stage, every non-layout "out" gets the next location, in source order, and
 * the name-to-location map is handed to the next stage, whose matching "in"
 * declarations get the same location.
 */
public class LayoutTransformer {
	private static final Logger LOGGER = LogManager.getLogger(LayoutTransformer.class);

	private static final ShaderType[] PIPELINE = {
			ShaderType.VERTEX, ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL,
			ShaderType.GEOMETRY, ShaderType.FRAGMENT
	};

	// The builtin numeric types the douira matcher accepted; struct and array types are left alone
	private static final Pattern BUILTIN_NUMERIC = Pattern.compile(
			"float|double|int|uint|bool|[iubd]?vec[234]|mat[234](?:x[234])?");

	private record Declaration(List<String> names, String prefix, String type, int order) {
	}

	// does transformations that require cross-stage type data
	public static void transformGrouped(Map<PatchShaderType, ShaderUnit> units, Parameters parameters) {
		Map<String, Integer> lastMap = null;
		for (ShaderType type : PIPELINE) {
			ShaderUnit current = units.get(PatchShaderType.fromGlShaderType(type)[0]);
			if (current == null) {
				continue;
			}

			if (lastMap != null) {
				transformIn(lastMap, current);
			}
			lastMap = transformOut(current);
		}
	}

	/**
	 * Gives every non-layout out declaration a location, in source order.
	 *
	 * @return the name to location map, for the next stage's in declarations
	 */
	public static Map<String, Integer> transformOut(ShaderUnit unit) {
		Map<String, Integer> map = new LinkedHashMap<>();
		int location = 0;

		for (Declaration declaration : findDeclarations(unit, GLSLLexer.OUT)) {
			for (String name : declaration.names()) {
				map.put(name, location);
				LOGGER.debug("Assigning out location {} to {}", location, name);

				unit.t.removeVariable(name);
				unit.declare(layoutDeclaration(location, declaration, "out", name));
				location++;
			}
		}
		return map;
	}

	/**
	 * Gives the in declarations whose names the previous stage declared out the
	 * same location as that declaration.
	 */
	public static void transformIn(Map<String, Integer> map, ShaderUnit unit) {
		for (Declaration declaration : findDeclarations(unit, GLSLLexer.IN)) {
			for (String name : declaration.names()) {
				Integer location = map.get(name);
				if (location == null) {
					continue;
				}

				unit.t.removeVariable(name);
				unit.declare(layoutDeclaration(location, declaration, "in", name));
			}
		}
	}

	/**
	 * The declarations with the given storage qualifier that have no layout
	 * qualifier, in source order. Each is read before anything is removed.
	 */
	private static List<Declaration> findDeclarations(ShaderUnit unit, int storageToken) {
		Set<GLSLParser.Single_declarationContext> contexts =
				Collections.newSetFromMap(new IdentityHashMap<>());
		contexts.addAll(unit.t.findQualifiers(storageToken).values());

		List<Declaration> declarations = new ArrayList<>();
		for (GLSLParser.Single_declarationContext context : contexts) {
			Declaration declaration = read(context);
			if (declaration != null) {
				declarations.add(declaration);
			}
		}
		declarations.sort(Comparator.comparingInt(Declaration::order));
		return declarations;
	}

	/**
	 * Reads one declaration. Returns null for layouts already present, arrays,
	 * and types that aren't builtin numeric.
	 */
	private static Declaration read(GLSLParser.Single_declarationContext context) {
		GLSLParser.Fully_specified_typeContext fullyTyped = context.fully_specified_type();
		if (fullyTyped == null || fullyTyped.type_specifier() == null) {
			return null;
		}

		String type = fullyTyped.type_specifier().getText();
		if (!BUILTIN_NUMERIC.matcher(type).matches()) {
			return null;
		}

		// Each qualifier is a single keyword or a layout(...); the storage keyword is rewritten
		List<String> prefixParts = new ArrayList<>();
		if (fullyTyped.type_qualifier() != null) {
			for (GLSLParser.Single_type_qualifierContext qualifier : fullyTyped.type_qualifier().single_type_qualifier()) {
				String text = qualifier.getText();
				if (text.startsWith("layout")) {
					return null;
				}
				if (!text.equals("in") && !text.equals("out")) {
					prefixParts.add(text);
				}
			}
		}

		// The first name is in the single declaration, the rest in the enclosing list
		List<GLSLParser.Typeless_declarationContext> members = new ArrayList<>();
		if (context.typeless_declaration() != null) {
			members.add(context.typeless_declaration());
		}
		if (context.getParent() instanceof GLSLParser.Init_declarator_listContext list) {
			members.addAll(list.typeless_declaration());
		}
		if (members.isEmpty()) {
			return null;
		}

		List<String> names = new ArrayList<>();
		int order = Integer.MAX_VALUE;
		for (GLSLParser.Typeless_declarationContext member : members) {
			if (member.array_specifier() != null || member.IDENTIFIER() == null) {
				return null;
			}
			names.add(member.IDENTIFIER().getText());
			order = Math.min(order, member.IDENTIFIER().getSymbol().getStartIndex());
		}

		String prefix = prefixParts.isEmpty() ? "" : String.join(" ", prefixParts) + " ";
		return new Declaration(names, prefix, type, order);
	}

	private static String layoutDeclaration(int location, Declaration declaration, String storage, String name) {
		return "layout(location = " + location + ") " + declaration.prefix() + storage + " "
				+ declaration.type() + " " + name + ";";
	}
}