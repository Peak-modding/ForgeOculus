package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;

import java.util.regex.Pattern;

/**
 * Composite / deferred pass, compatibility profile.
 *
 * Port of the douira-based CompositeTransformer onto TauMC. The core profile is
 * delegated to CompositeCoreTransformer. This path handles the legacy builtins
 * (gl_TextureMatrix, gl_MultiTexCoord0, ftransform, gl_Vertex and the matrices).
 * ShaderUnit prints every stage as #version 330 core, so the output has no
 * legacy builtins left to rely on.
 */
public class CompositeTransformer {
	// Scales the quad projection from (0, 1) to (-1, 1)
	private static final String QUAD_PROJECTION =
			"mat4(vec4(2.0, 0.0, 0.0, 0.0), vec4(0.0, 2.0, 0.0, 0.0), vec4(0.0), vec4(-1.0, -1.0, 0.0, 1.0))";

	public static void transform(ShaderUnit unit, Parameters parameters, boolean core) {
		if (core) {
			CompositeCoreTransformer.transform(unit, parameters);
			return;
		}

		// douira runs the common transform in core mode here, not compatibility mode
		CommonTransformer.transform(unit, parameters, true);

		CompositeDepthTransformer.transform(unit);

		// TODO: a more solid way to handle texture matrices
		// TODO: provide these values with uniforms
		for (int i = 0; i < 8; i++) {
			unit.replaceReferences("gl_TextureMatrix[" + i + "]", "mat4(1.0)");
		}

		// TODO: other fog things

		boolean vertex = parameters.type == PatchShaderType.VERTEX;

		if (vertex) {
			unit.replaceReferences("gl_MultiTexCoord0", "vec4(UV0, 0.0, 1.0)");
			unit.declare("in vec2 UV0;");
			CommonTransformer.replaceGlMultiTexCoordBounded(unit, 1, 7);
		}

		// No color attributes, the color is always solid white.
		unit.replaceReferences("gl_Color", "vec4(1.0, 1.0, 1.0, 1.0)");

		if (vertex) {
			// The initial value of the current normal is the unit vector, (0, 0, 1).
			// https://www.khronos.org/registry/OpenGL-Refpages/gl2.1/xhtml/glNormal.xml
			unit.replaceReferences("gl_Normal", "vec3(0.0, 0.0, 1.0)");
		}

		unit.replaceReferences("gl_NormalMatrix", "mat3(1.0)");

		if (vertex) {
			unit.declare("in vec3 Position;");

			// Declared before gl_Vertex is replaced, so its body is rewritten too
			if (usesIdentifier(unit, "ftransform")) {
				unit.declare("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
			}
			unit.replaceReferences("gl_Vertex", "vec4(Position, 1.0)");
		}

		// TODO: all transformed variants of the input matrices, preferably computed on the CPU side
		unit.replaceReferences("gl_ModelViewProjectionMatrix", "(gl_ProjectionMatrix * gl_ModelViewMatrix)");
		unit.replaceReferences("gl_ModelViewMatrix", "mat4(1.0)");

		// This is used to scale the quad projection matrix from (0, 1) to (-1, 1).
		unit.replaceReferences("gl_ProjectionMatrix", QUAD_PROJECTION);

		CommonTransformer.applyIntelHd4000Workaround(unit);
	}

	private static boolean usesIdentifier(ShaderUnit unit, String name) {
		return Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(unit.source).find();
	}
}