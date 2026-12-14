package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.SodiumParameters;
import org.taumc.glsl.Transformer;

import java.util.regex.Pattern;

/**
 * Embeddium / Sodium terrain path, compatibility profile.
 *
 * Port of the douira-based SodiumTransformer onto TauMC's glsl-transformation-lib.
 * The core profile is delegated to SodiumCoreTransformer.
 *
 * Order matters: douira's injections land in reverse, but the ported helpers
 * already emit their declarations in final order, so the sequence below is the
 * order the declarations are read in.
 */
public class SodiumTransformer {
	public static void transform(ShaderUnit unit, SodiumParameters parameters, boolean core) {
		if (core) {
			SodiumCoreTransformer.transform(unit, parameters);
			return;
		}

		Transformer t = unit.t;
		boolean vertex = parameters.type == PatchShaderType.VERTEX;

		CommonTransformer.transform(unit, parameters, false);

		SodiumVertexHelpers.replaceMidTexCoord(unit, 1.0f / 32768.0f);
		SodiumVertexHelpers.replaceMCEntity(unit);

		// Checked before the replacements below remove the names it looks for
		boolean needsNormal = usesIdentifier(unit, "gl_Normal") || usesIdentifier(unit, "at_tangent");
		boolean hasFtransform = usesIdentifier(unit, "ftransform");

		unit.replaceReferences("gl_TextureMatrix[0]", "mat4(1.0)");
		unit.replaceReferences("gl_TextureMatrix[1]", "iris_LightmapTextureMatrix");
		unit.declare("uniform mat4 iris_LightmapTextureMatrix;");
		t.rename("gl_ProjectionMatrix", "iris_ProjectionMatrix");

		if (vertex) {
			// Alias of gl_MultiTexCoord1 on 1.15+ for OptiFine.
			// See https://github.com/IrisShaders/Iris/issues/1149
			t.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");
			unit.declare("uniform vec2 u_TexCoordShrink;");

			unit.replaceReferences("gl_MultiTexCoord0",
					"vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0, 1.0)");
			unit.replaceReferences("gl_MultiTexCoord1", "vec4(_vert_tex_light_coord, 0.0, 1.0)");

			CommonTransformer.patchMultiTexCoord3(unit, parameters);

			// gl_MultiTexCoord0 and gl_MultiTexCoord1 are the only valid inputs (with
			// gl_MultiTexCoord2 and gl_MultiTexCoord3 as aliases); others are not valid.
			CommonTransformer.replaceGlMultiTexCoordBounded(unit, 4, 7);
		}

		t.rename("gl_Color", "_vert_color");

		if (vertex && needsNormal) {
			t.rename("gl_Normal", "irs_Normal");
			unit.replaceReferences("at_tangent", "irs_Tangent");
		}

		// TODO: the normal matrix should be a uniform computed on the CPU side
		unit.replaceReferences("gl_NormalMatrix", "iris_NormalMatrix");
		unit.declare(
				"uniform mat3 iris_NormalMatrix;",
				"uniform mat4 iris_ModelViewMatrixInverse;",
				"uniform mat4 iris_ProjectionMatrixInverse;");

		// TODO: all transformed variants of the input matrices, preferably computed on the CPU side
		t.rename("gl_ModelViewMatrix", "iris_ModelViewMatrix");
		t.rename("gl_ModelViewMatrixInverse", "iris_ModelViewMatrixInverse");
		t.rename("gl_ProjectionMatrixInverse", "iris_ProjectionMatrixInverse");

		if (vertex) {
			// The vertex positions come from the chunk vertex data. The init has to go
			// first: getVertexPosition reads _vert_position, which the init declares.
			SodiumVertexHelpers.injectVertInit(unit, needsNormal);

			unit.declare(
					"uniform mat4 iris_ProjectionMatrix;",
					"uniform mat4 iris_ModelViewMatrix;",
					"uniform vec3 u_RegionOffset;",
					// _draw_translation is replaced with Chunks[_draw_id].offset.xyz in Sodium
					"vec4 getVertexPosition() { return vec4(_vert_position + u_RegionOffset + _get_draw_translation(_draw_id), 1.0); }");

			// Declared before gl_Vertex is replaced, so its body is rewritten too
			if (hasFtransform) {
				unit.declare("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
			}
			unit.replaceReferences("gl_Vertex", "getVertexPosition()");
		} else {
			unit.declare(
					"uniform mat4 iris_ModelViewMatrix;",
					"uniform mat4 iris_ProjectionMatrix;");
		}

		// TODO: precompute the transformed input matrices on the CPU side
		unit.replaceReferences("gl_ModelViewProjectionMatrix", "(iris_ProjectionMatrix * iris_ModelViewMatrix)");

		CommonTransformer.applyIntelHd4000Workaround(unit);
	}

	private static boolean usesIdentifier(ShaderUnit unit, String name) {
		return Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(unit.source).find();
	}
}