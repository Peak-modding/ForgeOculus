package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

/**
 * Composite / deferred pass, core profile.
 *
 * Port of the douira-based CompositeCoreTransformer onto TauMC. Like the douira
 * version, this doesn't run CommonTransformer: the composite pass draws a
 * fullscreen quad, so the vertex stage only needs the matrices and attributes
 * the quad uses.
 */
public class CompositeCoreTransformer {
	// Scales the quad projection from (0, 1) to (-1, 1)
	private static final String QUAD_PROJECTION =
			"mat4(vec4(2.0, 0.0, 0.0, 0.0), vec4(0.0, 2.0, 0.0, 0.0), vec4(0.0), vec4(-1.0, -1.0, 0.0, 1.0))";

	public static void transform(ShaderUnit unit, Parameters parameters) {
		CompositeDepthTransformer.transform(unit);

		if (parameters.type == PatchShaderType.VERTEX) {
			Transformer t = unit.t;

			t.rename("vaPosition", "Position");
			t.rename("vaUV0", "UV0");

			unit.replaceReferences("modelViewMatrix", "mat4(1.0)");
			unit.replaceReferences("projectionMatrix", QUAD_PROJECTION);
			unit.replaceReferences("modelViewMatrixInverse", "mat4(1.0)");
			unit.replaceReferences("projectionMatrixInverse", "inverse(" + QUAD_PROJECTION + ")");
			unit.replaceReferences("textureMatrix", "mat4(1.0)");
		}
	}
}