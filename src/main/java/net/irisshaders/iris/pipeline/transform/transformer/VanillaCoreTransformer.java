package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import org.taumc.glsl.Transformer;

import static net.irisshaders.iris.pipeline.transform.transformer.CommonTransformer.addIfNotExists;

/**
 * Vanilla / gbuffers path, core profile.
 *
 * Port of the douira-based VanillaCoreTransformer onto TauMC. Core shaders
 * don't have the builtin matrices, so the matrix and attribute names are
 * rewritten to iris_* uniforms and inputs, and any that the shader doesn't
 * already declare are added.
 */
public class VanillaCoreTransformer {
	// Lightmap texture matrix as a literal, used when the lightmap input is absent
	private static final String LIGHTMAP_TEXTURE_MATRIX =
			"mat4(vec4(0.00390625, 0.0, 0.0, 0.0), vec4(0.0, 0.00390625, 0.0, 0.0), "
					+ "vec4(0.0, 0.0, 0.00390625, 0.0), vec4(0.03125, 0.03125, 0.03125, 1.0))";

	public static void transform(ShaderUnit unit, VanillaParameters parameters) {
		Transformer t = unit.t;
		var inputs = parameters.inputs;

		if (inputs.hasOverlay()) {
			if (!inputs.isText()) {
				EntityPatcher.patchOverlayColor(unit, parameters);
			}
			EntityPatcher.patchEntityId(unit, parameters);
		}

		CommonTransformer.transform(unit, parameters, true);

		t.rename("alphaTestRef", "iris_currentAlphaTest");
		t.rename("modelViewMatrix", "iris_ModelViewMat");
		t.rename("gl_ModelViewMatrix", "iris_ModelViewMat");
		t.rename("modelViewMatrixInverse", "iris_ModelViewMatInverse");
		t.rename("gl_ModelViewMatrixInverse", "iris_ModelViewMatInverse");
		t.rename("projectionMatrix", "iris_ProjMat");
		t.rename("gl_ProjectionMatrix", "iris_ProjMat");
		t.rename("projectionMatrixInverse", "iris_ProjMatInverse");
		t.rename("gl_ProjectionMatrixInverse", "iris_ProjMatInverse");
		t.rename("textureMatrix", "iris_TextureMat");

		unit.replaceReferences("gl_TextureMatrix[0]", "iris_TextureMat");
		unit.replaceReferences("gl_TextureMatrix[1]", LIGHTMAP_TEXTURE_MATRIX);
		unit.replaceReferences("gl_TextureMatrix[2]", LIGHTMAP_TEXTURE_MATRIX);

		addIfNotExists(unit, "iris_TextureMat", "mat4", "uniform");
		addIfNotExists(unit, "iris_ProjMat", "mat4", "uniform");
		addIfNotExists(unit, "iris_ProjMatInverse", "mat4", "uniform");
		addIfNotExists(unit, "iris_ModelViewMat", "mat4", "uniform");
		addIfNotExists(unit, "iris_ModelViewMatInverse", "mat4", "uniform");

		t.rename("normalMatrix", "iris_NormalMat");
		t.rename("gl_NormalMatrix", "iris_NormalMat");
		addIfNotExists(unit, "iris_NormalMat", "mat3", "uniform");

		t.rename("chunkOffset", "iris_ChunkOffset");
		addIfNotExists(unit, "iris_ChunkOffset", "vec3", "uniform");

		CommonTransformer.upgradeStorageQualifiers(unit, parameters);

		if (parameters.type == PatchShaderType.VERTEX) {
			unit.replaceReferences("gl_Vertex", "vec4(iris_Position, 1.0)");
			t.rename("vaPosition", "iris_Position");

			if (inputs.hasColor()) {
				unit.replaceReferences("vaColor", "iris_Color * iris_ColorModulator");
				unit.replaceReferences("gl_Color", "iris_Color * iris_ColorModulator");
			} else {
				unit.replaceReferences("vaColor", "iris_ColorModulator");
				unit.replaceReferences("gl_Color", "iris_ColorModulator");
			}

			t.rename("vaNormal", "iris_Normal");
			t.rename("gl_Normal", "iris_Normal");

			t.rename("vaUV0", "iris_UV0");
			unit.replaceReferences("gl_MultiTexCoord0", "vec4(iris_UV0, 0.0, 1.0)");

			if (inputs.hasLight()) {
				unit.replaceReferences("gl_MultiTexCoord1", "vec4(iris_UV2, 0.0, 1.0)");
				unit.replaceReferences("gl_MultiTexCoord2", "vec4(iris_UV2, 0.0, 1.0)");
			} else {
				unit.replaceReferences("gl_MultiTexCoord1", "vec4(240.0, 240.0, 0.0, 1.0)");
				unit.replaceReferences("gl_MultiTexCoord2", "vec4(240.0, 240.0, 0.0, 1.0)");
			}
			t.rename("vaUV2", "iris_UV2");
			t.rename("vaUV1", "iris_UV1");

			addIfNotExists(unit, "iris_Color", "vec4", "in");
			addIfNotExists(unit, "iris_ColorModulator", "vec4", "uniform");
			addIfNotExists(unit, "iris_Position", "vec3", "in");
			addIfNotExists(unit, "iris_Normal", "vec3", "in");
			addIfNotExists(unit, "iris_UV0", "vec2", "in");
			addIfNotExists(unit, "iris_UV1", "vec2", "in");
			addIfNotExists(unit, "iris_UV2", "vec2", "in");
		}
	}
}