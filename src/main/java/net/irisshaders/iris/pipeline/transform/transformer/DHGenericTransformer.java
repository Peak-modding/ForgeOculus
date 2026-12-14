package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.gl.shader.ShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

/**
 * Distant Horizons generic path (TauMC port).
 */
public class DHGenericTransformer {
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
				"vec4 getVertexPosition() { return vec4(_vert_position, 1.0); }"
			);
			unit.replaceReferences("gl_Vertex", "getVertexPosition()");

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
			"uniform ivec3 uOffsetChunk;",
			"uniform vec3 uOffsetSubChunk;",
			"uniform ivec3 uCameraPosChunk;",
			"uniform vec3 uCameraPosSubChunk;",
			"uniform int uSkyLight;",
			"uniform int uBlockLight;",
			"const vec3 irisNormals[6] = vec3[](vec3(0,0,-1),vec3(0,0,1),vec3(-1,0,0),vec3(1,0,0),vec3(0,-1,0),vec3(0,1,0));",
			"void _vert_init() {\n" +
				"\tvec3 trans = (aTranslateChunk + uOffsetChunk - uCameraPosChunk) * 16.0;\n" +
				"\ttrans += (aTranslateSubChunk + uOffsetSubChunk - uCameraPosSubChunk);\n" +
				"\tmat4 transform = mat4(\n" +
				"\t\taScale.x, 0.0,      0.0,      0.0,\n" +
				"\t\t0.0,      aScale.y, 0.0,      0.0,\n" +
				"\t\t0.0,      0.0,      aScale.z, 0.0,\n" +
				"\t\ttrans.x,  trans.y,  trans.z,  1.0\n" +
				"\t);\n" +
				"\t_vert_position = (transform * vec4(vPosition, 1.0)).xyz;\n" +
				"\t_vert_normal = irisNormals[int(floor(float(gl_VertexID) / 4))];\n" +
				"\tfloat blockLight = (float(uBlockLight)+0.5) / 16.0;\n" +
				"\tfloat skyLight = (float(uSkyLight)+0.5) / 16.0;\n" +
				"\t_vert_tex_light_coord = vec2(blockLight, skyLight);\n" +
				"\tdhMaterialId = aMaterial;\n" +
				"\t_vert_color = iris_color;\n" +
				"}"
		);

		CommonTransformer.addIfNotExists(unit, "iris_color", "vec4", "in", 1);
		CommonTransformer.addIfNotExists(unit, "aScale", "vec3", "in", 2);
		CommonTransformer.addIfNotExists(unit, "aTranslateChunk", "ivec3", "in", 3);
		CommonTransformer.addIfNotExists(unit, "aTranslateSubChunk", "vec3", "in", 4);
		CommonTransformer.addIfNotExists(unit, "aMaterial", "int", "in", 5);
		CommonTransformer.addIfNotExists(unit, "vPosition", "vec3", "in", 0);
		unit.prependMain("_vert_init();");
	}
}
