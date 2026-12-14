package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.gl.shader.ShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

/**
 * Distant Horizons terrain path (TauMC port).
 */
public class DHTerrainTransformer {
	public static void transform(ShaderUnit unit, Parameters parameters, boolean core) {
		CommonTransformer.transform(unit, parameters, false);

		Transformer t = unit.t;

		unit.replaceReferences("gl_TextureMatrix[0]", "mat4(1.0)");
		unit.replaceReferences("gl_TextureMatrix[1]", "mat4(1.0)");
		t.rename("gl_ProjectionMatrix", "iris_ProjectionMatrix");

		if (parameters.type.glShaderType == ShaderType.VERTEX) {
			// Alias of gl_MultiTexCoord1 on 1.15+ for OptiFine
			// See https://github.com/IrisShaders/Iris/issues/1149
			t.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");

			unit.replaceReferences("gl_MultiTexCoord0", "vec4(0.0, 0.0, 0.0, 1.0)");
			unit.replaceReferences("gl_MultiTexCoord1", "vec4(_vert_tex_light_coord, 0.0, 1.0)");

			// gl_MultiTexCoord0 and gl_MultiTexCoord1 are the only valid inputs
			CommonTransformer.replaceGlMultiTexCoordBounded(unit, 4, 7);
		}

		t.rename("gl_Color", "_vert_color");

		if (parameters.type.glShaderType == ShaderType.VERTEX) {
			unit.replaceReferences("gl_Normal", "_vert_normal");
		}

		unit.replaceReferences("gl_NormalMatrix", "iris_NormalMatrix");
		unit.declare("uniform mat3 iris_NormalMatrix;");
		unit.declare("uniform mat4 iris_ModelViewMatrixInverse;");
		unit.declare("uniform mat4 iris_ProjectionMatrixInverse;");

		t.rename("gl_ModelViewMatrix", "iris_ModelViewMatrix");
		t.rename("gl_ModelViewMatrixInverse", "iris_ModelViewMatrixInverse");
		t.rename("gl_ProjectionMatrixInverse", "iris_ProjectionMatrixInverse");

		if (parameters.type.glShaderType == ShaderType.VERTEX) {
			if (unit.source.contains("ftransform") || t.containsCall("ftransform")) {
				unit.declare("vec4 ftransform() { return gl_ModelViewProjectionMatrix * gl_Vertex; }");
			}
			unit.declare(
				"uniform mat4 iris_ProjectionMatrix;",
				"uniform mat4 iris_ModelViewMatrix;",
				"vec4 getVertexPosition() { return vec4(modelOffset + _vert_position, 1.0); }"
			);
			unit.replaceReferences("gl_Vertex", "getVertexPosition()");

			// inject after the above so _vert_position is in scope for getVertexPosition
			injectVertInit(unit);
		} else {
			unit.declare(
				"uniform mat4 iris_ModelViewMatrix;",
				"uniform mat4 iris_ProjectionMatrix;"
			);
		}

		unit.replaceReferences("gl_ModelViewProjectionMatrix",
			"(iris_ProjectionMatrix * iris_ModelViewMatrix)");

		CommonTransformer.applyIntelHd4000Workaround(unit);
	}

	public static void injectVertInit(ShaderUnit unit) {
		unit.declare(
			"vec3 _vert_position;",
			"vec2 _vert_tex_light_coord;",
			"int dhMaterialId;",
			"vec4 _vert_color;",
			"vec3 _vert_normal;",
			"uniform float mircoOffset;",
			"uniform vec3 modelOffset;",
			"const vec3 irisNormals[6] = vec3[](vec3(0,-1,0),vec3(0,1,0),vec3(0,0,-1),vec3(0,0,1),vec3(-1,0,0),vec3(1,0,0));",
			"void _vert_init() {" +
				"    uint meta = vPosition.a;\n" +
				"uint mirco = (meta & 0xFF00u) >> 8u; // mirco offset which is a xyz 2bit value\n" +
				"    // 0b00 = no offset\n" +
				"    // 0b01 = positive offset\n" +
				"    // 0b11 = negative offset\n" +
				"    // format is: 0b00zzyyxx\n" +
				"    float mx = (mirco & 1u)!=0u ? mircoOffset : 0.0;\n" +
				"    mx = (mirco & 2u)!=0u ? -mx : mx;\n" +
				"    float my = (mirco & 4u)!=0u ? mircoOffset : 0.0;\n" +
				"    my = (mirco & 8u)!=0u ? -my : my;\n" +
				"    float mz = (mirco & 16u)!=0u ? mircoOffset : 0.0;\n" +
				"    mz = (mirco & 32u)!=0u ? -mz : mz;\n" +
				"        uint lights = meta & 0xFFu;\n" +
				"_vert_position = (vPosition.xyz + vec3(mx, 0, mz));" +
				"_vert_normal = irisNormals[irisExtra.y];" +
				"dhMaterialId = int(irisExtra.x);" +
				"_vert_tex_light_coord = vec2((float(lights/16u)+0.5) / 16.0, (mod(float(lights), 16.0)+0.5) / 16.0);" +
				"_vert_color = iris_color; }"
		);

		CommonTransformer.addIfNotExists(unit, "iris_color", "vec4", "in");
		CommonTransformer.addIfNotExists(unit, "vPosition", "uvec4", "in");
		CommonTransformer.addIfNotExists(unit, "irisExtra", "uvec4", "in");
		unit.prependMain("_vert_init();");
	}
}
