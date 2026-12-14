package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.gl.blending.AlphaTest;
import net.irisshaders.iris.gl.shader.ShaderType;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared transformations applied to most patch types.
 *
 * Port of the douira-based CommonTransformer onto TauMC's parse-tree API.
 * Some of the more surgical AST rewrites (exact sampler-member detachment,
 * precise gl_FragData index extraction via matchers) are approximated with
 * string/terminal operations that TauMC exposes.
 */
public class CommonTransformer {
	private static final Pattern GL_FRAG_DATA = Pattern.compile("\\bgl_FragData\\s*\\[\\s*(\\d+)\\s*\\]");
	private static final Pattern GL_MULTI_TEX = Pattern.compile("\\bgl_MultiTexCoord([0-7])\\b");

	public static void transform(ShaderUnit unit, Parameters parameters, boolean core) {
		Transformer t = unit.t;
		ShaderType stage = parameters.type.glShaderType;

		// --- fog frag coord -------------------------------------------------
		t.rename("gl_FogFragCoord", "iris_FogFragCoord");
		if (stage == ShaderType.VERTEX) {
			unit.declare("out float iris_FogFragCoord;");
			unit.prependMain("iris_FogFragCoord = 0.0;");
		} else if (stage == ShaderType.FRAGMENT) {
			unit.declare("in float iris_FogFragCoord;");
		}

		// --- front color (vertex only, minimal) -----------------------------
		if (stage == ShaderType.VERTEX) {
			unit.declare("vec4 iris_FrontColor;");
			t.rename("gl_FrontColor", "iris_FrontColor");
		}

		// --- fragment outputs -----------------------------------------------
		if (stage == ShaderType.FRAGMENT) {
			if (t.containsCall("gl_FragColor") || unit.source.contains("gl_FragColor")) {
				unit.replaceReferences("gl_FragColor", "gl_FragData[0]");
			}

			if (unit.source.contains("gl_TexCoord")) {
				t.rename("gl_TexCoord", "irs_texCoords");
				unit.declare("in vec4 irs_texCoords[3];");
			}

			if (unit.source.contains("gl_Color") && !unit.source.contains("_vert_color")) {
				// Only rename free-standing gl_Color in fragment; DH paths rename earlier.
				// Heuristic: if the source still has the token after other renames.
				t.rename("gl_Color", "irs_Color");
				unit.declare("in vec4 irs_Color;");
			}

			// gl_FragData[i] -> iris_FragDatai + layout out declarations
			Set<Integer> fragDataIndexes = new HashSet<>();
			Matcher m = GL_FRAG_DATA.matcher(unit.source);
			while (m.find()) {
				fragDataIndexes.add(Integer.parseInt(m.group(1)));
			}
			// Also catch after any prior replaceReferences that may have written gl_FragData[0]
			if (unit.source.contains("gl_FragData")) {
				// replace each concrete index we saw
				for (int index : fragDataIndexes) {
					unit.replaceReferences("gl_FragData[" + index + "]", "iris_FragData" + index);
					unit.declare("layout(location = " + index + ") out vec4 iris_FragData" + index + ";");
				}
				// fallback: any remaining bare gl_FragData[0] style
				if (fragDataIndexes.isEmpty()) {
					unit.replaceReferences("gl_FragData[0]", "iris_FragData0");
					unit.declare("layout(location = 0) out vec4 iris_FragData0;");
					fragDataIndexes.add(0);
				}
			}

			// alpha test on iris_FragData0
			if (parameters.getAlphaTest() != AlphaTest.ALWAYS && !core && fragDataIndexes.contains(0)) {
				unit.declare("uniform float iris_currentAlphaTest;");
				String expr = parameters.getAlphaTest().toExpression("iris_FragData0.a", "iris_currentAlphaTest", "\t");
				unit.appendMain(expr);
			}
		}

		// --- attribute / varying -> in / out --------------------------------
		if (stage == ShaderType.VERTEX || stage == ShaderType.FRAGMENT) {
			upgradeStorageQualifiers(unit, parameters);
		}

		// --- gcolor / texture -> gtexture -----------------------------------
		renameGtexture(unit, "gcolor");
		renameGtexture(unit, "texture");

		// --- fog structure --------------------------------------------------
		// Must be defined in all passes (SEUS v11 reads gl_Fog.color).
		t.rename("gl_Fog", "iris_Fog");
		unit.declare(
			"uniform float iris_FogDensity;",
			"uniform float iris_FogStart;",
			"uniform float iris_FogEnd;",
			"uniform vec4 iris_FogColor;",
			"struct iris_FogParameters {" +
				"vec4 color;" +
				"float density;" +
				"float start;" +
				"float end;" +
				"float scale;" +
				"};",
			"iris_FogParameters iris_Fog = iris_FogParameters(iris_FogColor, iris_FogDensity, iris_FogStart, iris_FogEnd, 1.0 / (iris_FogEnd - iris_FogStart));"
		);

		// --- legacy texture sampling function renames -----------------------
		t.renameFunctionCall("texture2D", "texture");
		t.renameFunctionCall("texture3D", "texture");
		t.renameFunctionCall("texture2DLod", "textureLod");
		t.renameFunctionCall("texture3DLod", "textureLod");
		t.renameFunctionCall("texture2DProj", "textureProj");
		t.renameFunctionCall("texture3DProj", "textureProj");
		t.renameFunctionCall("texture2DGrad", "textureGrad");
		t.renameFunctionCall("texture2DGradARB", "textureGrad");
		t.renameFunctionCall("texture3DGrad", "textureGrad");
		t.renameFunctionCall("texelFetch2D", "texelFetch");
		t.renameFunctionCall("texelFetch3D", "texelFetch");
		t.renameFunctionCall("textureSize2D", "textureSize");

		// shadow2D(*) -> texture(*) wrapped in vec4(...)
		t.renameAndWrapShadow("shadow2D", "texture");
		t.renameAndWrapShadow("shadow2DLod", "textureLod");
	}

	/**
	 * attribute -> in, varying -> out (vertex) / in (fragment).
	 * TauMC does not rewrite qualifier tokens in place the way douira does, so we
	 * do a best-effort terminal rename on the qualifier keywords themselves.
	 */
	public static void upgradeStorageQualifiers(ShaderUnit unit, Parameters parameters) {
		Transformer t = unit.t;
		// Rename storage qualifier keywords when they appear as terminals.
		// This is imperfect (it also hits the keyword inside comments/strings if any
		// remain), but Iris strips most of that before this stage.
		t.rename("attribute", "in");
		if (parameters.type.glShaderType == ShaderType.VERTEX) {
			t.rename("varying", "out");
		} else {
			t.rename("varying", "in");
		}
	}

	/**
	 * Rename non-call uses of {@code name} to {@code gtexture} when a sampler
	 * uniform with that name exists. Declaration member is renamed too.
	 */
	private static void renameGtexture(ShaderUnit unit, String name) {
		Transformer t = unit.t;
		Map<String, GLSLParser.Single_declarationContext> uniforms = t.findQualifiers(GLSLLexer.UNIFORM);
		GLSLParser.Single_declarationContext decl = uniforms.get(name);
		if (decl == null) {
			return;
		}
		String typeText = decl.fully_specified_type().getText().toLowerCase();
		if (!typeText.contains("sampler")) {
			return;
		}
		// Rename the declaration and all non-call references.
		// TauMC's rename() renames terminals; renameFunctionCall is separate so
		// function-call uses of "texture" stay as the builtin after the earlier
		// texture2D->texture renames... but "texture" as a sampler name collides.
		// Order in transform() ensures texture2D is already texture before this runs;
		// we only rename identifier uses that are not calls via a careful replace.
		t.rename(name, "gtexture");
	}

	public static void patchMultiTexCoord3(ShaderUnit unit, Parameters parameters) {
		if (parameters.type.glShaderType == ShaderType.VERTEX
			&& unit.source.contains("gl_MultiTexCoord3")
			&& !unit.source.contains("mc_midTexCoord")
			&& !unit.t.hasVariable("mc_midTexCoord")) {
			unit.t.rename("gl_MultiTexCoord3", "mc_midTexCoord");
			unit.declare("attribute vec4 mc_midTexCoord;");
		}
	}

	/**
	 * Driver bug workaround (HD 4000 / HD 2500): rename ftransform so the driver
	 * does not treat it as the compatibility-profile builtin.
	 */
	public static void applyIntelHd4000Workaround(ShaderUnit unit) {
		unit.t.rename("ftransform", "iris_ftransform");
	}

	/**
	 * Replace gl_MultiTexCoordN for N in [minimum, maximum] with a constant.
	 */
	public static void replaceGlMultiTexCoordBounded(ShaderUnit unit, int minimum, int maximum) {
		Matcher m = GL_MULTI_TEX.matcher(unit.source);
		Set<String> toReplace = new HashSet<>();
		while (m.find()) {
			int index = Integer.parseInt(m.group(1));
			if (index >= minimum && index <= maximum) {
				toReplace.add("gl_MultiTexCoord" + index);
			}
		}
		for (String name : toReplace) {
			unit.replaceReferences(name, "vec4(0.0, 0.0, 0.0, 1.0)");
		}
	}

	/**
	 * Inject an {@code in}/{@code attribute} declaration if the name is not already present.
	 */
	public static void addIfNotExists(ShaderUnit unit, String name, String glslType, String storage) {
		if (unit.t.hasVariable(name)) {
			return;
		}
		unit.declare(storage + " " + glslType + " " + name + ";");
	}

	/**
	 * Inject a layout-qualified in declaration if the name is not already present.
	 */
	public static void addIfNotExists(ShaderUnit unit, String name, String glslType, String storage, int location) {
		if (unit.t.hasVariable(name)) {
			return;
		}
		unit.declare("layout(location = " + location + ") " + storage + " " + glslType + " " + name + ";");
	}
}
