package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.SodiumParameters;
import org.taumc.glsl.Transformer;

import java.util.regex.Pattern;

/**
 * Embeddium / Sodium terrain path, core profile.
 *
 * Port of the douira-based SodiumCoreTransformer onto TauMC. Unlike the
 * compatibility path, this does not run CommonTransformer: the douira core
 * path calls it on its own, and this matches that.
 */
public class SodiumCoreTransformer {
	public static void transform(ShaderUnit unit, SodiumParameters parameters) {
		Transformer t = unit.t;

		t.rename("alphaTestRef", "iris_currentAlphaTest");
		t.rename("modelViewMatrix", "iris_ModelViewMatrix");
		t.rename("modelViewMatrixInverse", "iris_ModelViewMatrixInverse");
		t.rename("projectionMatrix", "iris_ProjectionMatrix");
		t.rename("projectionMatrixInverse", "iris_ProjectionMatrixInverse");
		t.rename("normalMatrix", "iris_NormalMatrix");
		t.rename("chunkOffset", "u_RegionOffset");

		if (parameters.type == PatchShaderType.VERTEX) {
			// Decided before the replacements below, which remove the names this checks for
			boolean needsNormal = usesIdentifier(unit, "vaNormal") || usesIdentifier(unit, "at_tangent");

			// _draw_translation is replaced with Chunks[_draw_id].offset.xyz in Sodium
			unit.replaceReferences("vaPosition", "_vert_position + _get_draw_translation(_draw_id)");
			unit.replaceReferences("vaColor", "_vert_color");
			unit.replaceReferences("vaNormal", "irs_Normal");
			unit.replaceReferences("at_tangent", "irs_Tangent");

			unit.replaceReferences("vaUV0", "_vert_tex_diffuse_coord");
			unit.replaceReferences("vaUV1", "ivec2(0, 10)");
			unit.replaceReferences("vaUV2", "a_LightAndData.xy");

			unit.replaceReferences("textureMatrix", "mat4(1.0)");
			SodiumVertexHelpers.replaceMidTexCoord(unit, 1.0f / 32768.0f);
			SodiumVertexHelpers.replaceMCEntity(unit);

			SodiumVertexHelpers.injectVertInit(unit, needsNormal);
		}
	}

	private static boolean usesIdentifier(ShaderUnit unit, String name) {
		return Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(unit.source).find();
	}
}