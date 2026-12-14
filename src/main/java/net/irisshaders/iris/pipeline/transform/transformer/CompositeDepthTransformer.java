package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;

/**
 * Composite-specific depth sampling fix (centerDepthSmooth).
 */
public class CompositeDepthTransformer {
	public static void transform(ShaderUnit unit) {
		Transformer t = unit.t;

		// replace original declaration ("uniform float centerDepthSmooth;")
		if (t.findQualifiers(GLSLLexer.UNIFORM).containsKey("centerDepthSmooth")
			&& t.findType("centerDepthSmooth") == GLSLLexer.FLOAT) {
			t.removeVariable("centerDepthSmooth");

			unit.declare("uniform sampler2D iris_centerDepthSmooth;");

			// if centerDepthSmooth is not declared as a uniform, we don't make it available
			unit.replaceReferences("centerDepthSmooth",
				"texture2D(iris_centerDepthSmooth, vec2(0.5)).r");
		}
	}
}
