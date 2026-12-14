package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import org.taumc.glsl.Transformer;

/**
 * Vanilla / gbuffers path.
 *
 * Port of the douira-based VanillaTransformer (compatibility profile) onto
 * TauMC's glsl-transformation-lib. Every rewrite follows the douira version in
 * the same order, because later rewrites depend on earlier ones (for example
 * ftransform is injected before gl_Vertex is replaced, so its body gets
 * rewritten too). The core profile is delegated to VanillaCoreTransformer.
 */
public class VanillaTransformer {
	public static void transform(ShaderUnit unit, VanillaParameters parameters, boolean core) {
		if (core) {
			VanillaCoreTransformer.transform(unit, parameters);
			return;
		}

		// Entity patching runs before CommonTransformer so the attributes it adds get
		// the same renames. Same order as the douira version.
		var inputs = parameters.inputs;
		if (inputs.hasOverlay()) {
			EntityPatcher.patchOverlayColor(unit, parameters);
			EntityPatcher.patchEntityId(unit, parameters);
		} else if (inputs.isText()) {
			EntityPatcher.patchEntityId(unit, parameters);
		}

		CommonTransformer.transform(unit, parameters, false);

		Transformer t = unit.t;

		if (parameters.type == PatchShaderType.VERTEX) {
			// gl_MultiTexCoord2 is an alias of gl_MultiTexCoord1 on 1.15+ for OptiFine.
			// See https://github.com/IrisShaders/Iris/issues/1149
			t.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");

			if (inputs.hasTex()) {
				unit.replaceReferences("gl_MultiTexCoord0", "vec4(iris_UV0, 0.0, 1.0)");
				unit.declare("in vec2 iris_UV0;");
			} else {
				unit.replaceReferences("gl_MultiTexCoord0", "vec4(0.5, 0.5, 0.0, 1.0)");
			}

			if (inputs.isIE()) {
				unit.replaceReferences("gl_MultiTexCoord1", "vec4(iris_LightUV, 0.0, 1.0)");
				unit.declare("uniform ivec2 iris_LightUV;");
			} else if (inputs.hasLight()) {
				unit.replaceReferences("gl_MultiTexCoord1", "vec4(iris_UV2, 0.0, 1.0)");
				unit.declare("in ivec2 iris_UV2;");
			} else {
				unit.replaceReferences("gl_MultiTexCoord1", "vec4(240.0, 240.0, 0.0, 1.0)");
			}

			CommonTransformer.patchMultiTexCoord3(unit, parameters);

			// gl_MultiTexCoord0 and gl_MultiTexCoord1 are the only valid inputs (with
			// gl_MultiTexCoord2 and gl_MultiTexCoord3 as aliases); others are not valid.
			CommonTransformer.replaceGlMultiTexCoordBounded(unit, 4, 7);
		}

		unit.declare("uniform vec4 iris_ColorModulator;");

		if (inputs.hasColor() && parameters.type == PatchShaderType.VERTEX) {
			// TODO: handle the fragment / geometry stages here as well
			if (parameters.alpha.reference() == Float.MAX_VALUE) {
				unit.replaceReferences("gl_Color",
						"vec4((iris_Color * iris_ColorModulator).rgb, iris_ColorModulator.a)");
			} else {
				unit.replaceReferences("gl_Color", "(iris_Color * iris_ColorModulator)");
			}
			unit.declare("in vec4 iris_Color;");
		} else if (inputs.isGlint()) {
			unit.declare("uniform float iris_GlintAlpha;");
			// iris_ColorModulator applies regardless of the alpha test state
			unit.replaceReferences("gl_Color",
					"vec4(iris_ColorModulator.rgb, iris_ColorModulator.a * iris_GlintAlpha)");
		} else {
			// iris_ColorModulator applies regardless of the alpha test state
			t.rename("gl_Color", "iris_ColorModulator");
		}

		if (parameters.type == PatchShaderType.VERTEX) {
			if (inputs.hasNormal()) {
				if (!inputs.isNewLines()) {
					t.rename("gl_Normal", "iris_Normal");
				} else {
					unit.replaceReferences("gl_Normal", "vec3(0.0, 0.0, 1.0)");
				}
				unit.declare("in vec3 iris_Normal;");
			} else {
				unit.replaceReferences("gl_Normal", "vec3(0.0, 0.0, 1.0)");
			}
		}

		unit.declare(
				"uniform mat4 iris_LightmapTextureMatrix;",
				"uniform mat4 iris_TextureMat;",
				"uniform mat4 iris_ModelViewMat;");

		// TODO: a more solid way to handle texture matrices
		unit.replaceReferences("gl_TextureMatrix[0]", "iris_TextureMat");
		unit.replaceReferences("gl_TextureMatrix[1]", "iris_LightmapTextureMatrix");

		// TODO: the normal matrix should be a uniform computed on the CPU side
		unit.replaceReferences("gl_NormalMatrix", "iris_NormalMat");
		unit.replaceReferences("gl_ModelViewMatrixInverse", "iris_ModelViewMatInverse");
		unit.replaceReferences("gl_ProjectionMatrixInverse", "iris_ProjMatInverse");
		unit.declare(
				"uniform mat3 iris_NormalMat;",
				"uniform mat4 iris_ProjMatInverse;",
				"uniform mat4 iris_ModelViewMatInverse;");

		if (parameters.type == PatchShaderType.VERTEX) {
			unit.declare("in vec3 iris_Position;");

			// Must be injected before gl_Vertex is replaced, so its body is rewritten too
			if (t.containsCall("ftransform")) {
				unit.declare("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
			}

			if (inputs.isNewLines()) {
				unit.replaceReferences("gl_Vertex", "vec4(iris_Position + iris_vertex_offset, 1.0)");

				// Wrap the original main in our own main so the line widening can run it twice.
				// TRANSFORM: this is fine since the attribute transformer uses a different name
				// in the vertex shader.
				t.rename("main", "irisMain");
				unit.declare("vec3 iris_vertex_offset = vec3(0.0);");

				t.injectAtEnd("uniform vec2 iris_ScreenSize;");
				t.injectAtEnd("uniform float iris_LineWidth;");
				t.injectAtEnd("""
					void iris_widen_lines(vec4 linePosStart, vec4 linePosEnd) {
						vec3 ndc1 = linePosStart.xyz / linePosStart.w;
						vec3 ndc2 = linePosEnd.xyz / linePosEnd.w;
						vec2 lineScreenDirection = normalize((ndc2.xy - ndc1.xy) * iris_ScreenSize);
						vec2 lineOffset = vec2(-lineScreenDirection.y, lineScreenDirection.x) * iris_LineWidth / iris_ScreenSize;
						if (lineOffset.x < 0.0) {
							lineOffset *= -1.0;
						}
						if (gl_VertexID % 2 == 0) {
							gl_Position = vec4((ndc1 + vec3(lineOffset, 0.0)) * linePosStart.w, linePosStart.w);
						} else {
							gl_Position = vec4((ndc1 - vec3(lineOffset, 0.0)) * linePosStart.w, linePosStart.w);
						}
					}
					""");
				t.injectAtEnd("""
					void main() {
						iris_vertex_offset = iris_Normal;
						irisMain();
						vec4 linePosEnd = gl_Position;
						gl_Position = vec4(0.0);
						iris_vertex_offset = vec3(0.0);
						irisMain();
						vec4 linePosStart = gl_Position;
						iris_widen_lines(linePosStart, linePosEnd);
					}
					""");
			} else {
				unit.replaceReferences("gl_Vertex", "vec4(iris_Position, 1.0)");
			}
		}

		// TODO: precompute the transformed input matrices on the CPU side
		unit.replaceReferences("gl_ModelViewProjectionMatrix", "(gl_ProjectionMatrix * gl_ModelViewMatrix)");

		StringBuilder modelView = new StringBuilder("(");
		// The line path needs the view scale, and the chunk offset is injected separately
		if (inputs.isNewLines()) {
			unit.declare(
					"const float iris_VIEW_SHRINK = 1.0 - (1.0 / 256.0);",
					"const mat4 iris_VIEW_SCALE = mat4(" +
							"iris_VIEW_SHRINK, 0.0, 0.0, 0.0," +
							"0.0, iris_VIEW_SHRINK, 0.0, 0.0," +
							"0.0, 0.0, iris_VIEW_SHRINK, 0.0," +
							"0.0, 0.0, 0.0, 1.0);");
			modelView.append("iris_VIEW_SCALE * ");
		}
		modelView.append("iris_ModelViewMat");
		if (parameters.hasChunkOffset) {
			unit.declare(
					"uniform vec3 iris_ChunkOffset;",
					"mat4 _iris_internal_translate(vec3 offset) {" +
							"return mat4(1.0, 0.0, 0.0, 0.0," +
							"0.0, 1.0, 0.0, 0.0," +
							"0.0, 0.0, 1.0, 0.0," +
							"offset.x, offset.y, offset.z, 1.0); }");
			modelView.append(" * _iris_internal_translate(iris_ChunkOffset)");
		}
		modelView.append(")");
		unit.replaceReferences("gl_ModelViewMatrix", modelView.toString());

		t.rename("gl_ProjectionMatrix", "iris_ProjMat");
		unit.declare("uniform mat4 iris_ProjMat;");
	}
}