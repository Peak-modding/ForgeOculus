package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import org.taumc.glsl.Transformer;

import java.util.regex.Pattern;

/**
 * Entity color / overlay and entity id plumbing for the vanilla path.
 *
 * Port of the douira-based EntityPatcher onto TauMC's glsl-transformation-lib.
 *
 * douira deleted uniform declarations with a structural matcher. TauMC's
 * removeVariable matches by name alone, so it would also hit a local variable
 * of the same name when the uniform is absent. Every removal here is therefore
 * gated on a source-level check for the exact uniform declaration.
 */
public class EntityPatcher {
	private static final String OVERLAY_TYPE_VEC4 = "vec4";
	private static final String ENTITY_ID_TYPE_INT = "int";

	// Add entity color -> overlay color attribute support.
	public static void patchOverlayColor(ShaderUnit unit, VanillaParameters parameters) {
		removeUniform(unit, OVERLAY_TYPE_VEC4, "entityColor");

		boolean ie = parameters.inputs.isIE();
		PatchShaderType type = parameters.type;
		Transformer t = unit.t;

		if (type == PatchShaderType.VERTEX) {
			// TODO: entityColor is exposed to this stage even when it isn't declared
			// here, which the pass-through behavior needs.
			unit.declare(
					"uniform sampler2D iris_overlay;",
					"out vec4 entityColor;",
					"out vec4 iris_vertexColor;",
					ie ? "uniform ivec2 iris_OverlayUV;" : "in ivec2 iris_UV1;");

			// Wrap the existing main so the overlay color reaches the next stage.
			unit.prependMain(
					"vec4 overlayColor = texelFetch(iris_overlay, " + (ie ? "iris_OverlayUV" : "iris_UV1") + ", 0);",
					"entityColor = vec4(overlayColor.rgb, 1.0 - overlayColor.a);",
					"iris_vertexColor = iris_Color;",
					// Workaround for a shader pack bug:
					// https://github.com/IrisShaders/Iris/issues/1549
					// Some shader packs ignore alpha and assume rgb is zero without a hit flash.
					"entityColor.rgb *= float(entityColor.a != 0.0);");
		} else if (type == PatchShaderType.TESS_CONTROL) {
			// Read the color from the first vertex.
			unit.replaceReferences("entityColor", "entityColor[gl_InvocationID]");

			// TODO: passthrough behavior
			unit.declare(
					"patch out vec4 entityColorTCS;",
					"in vec4 entityColor[];",
					"out vec4 iris_vertexColorTCS[];",
					"in vec4 iris_vertexColor[];");
			unit.prependMain(
					"entityColorTCS = entityColor[gl_InvocationID];",
					"iris_vertexColorTCS[gl_InvocationID] = iris_vertexColor[gl_InvocationID];");
		} else if (type == PatchShaderType.TESS_EVAL) {
			// Read the color from the tessellation control stage.
			unit.replaceReferences("entityColor", "entityColorTCS");

			// TODO: passthrough behavior
			unit.declare(
					"out vec4 entityColorTES;",
					"patch in vec4 entityColorTCS;",
					"out vec4 iris_vertexColorTES;",
					"in vec4 iris_vertexColorTCS[];");
			unit.prependMain(
					"entityColorTES = entityColorTCS;",
					"iris_vertexColorTES = iris_vertexColorTCS[0];");
		} else if (type == PatchShaderType.GEOMETRY) {
			// Read the color from the first vertex.
			unit.replaceReferences("entityColor", "entityColor[0]");

			// TODO: passthrough behavior
			unit.declare(
					"out vec4 entityColorGS;",
					"in vec4 entityColor[];",
					"out vec4 iris_vertexColorGS;",
					"in vec4 iris_vertexColor[];");
			unit.prependMain(
					"entityColorGS = entityColor[0];",
					"iris_vertexColorGS = iris_vertexColor[0];");

			if (parameters.hasTesselation) {
				t.rename("iris_vertexColor", "iris_vertexColorTES");
				t.rename("entityColor", "entityColorTES");
			}
		} else if (type == PatchShaderType.FRAGMENT) {
			unit.declare("in vec4 entityColor;", "in vec4 iris_vertexColor;");
			unit.prependMain("float iris_vertexColorAlpha = iris_vertexColor.a;");

			// Different output names avoid a collision in the geometry shader.
			if (parameters.hasGeometry) {
				t.rename("entityColor", "entityColorGS");
				t.rename("iris_vertexColor", "iris_vertexColorGS");
			} else if (parameters.hasTesselation) {
				t.rename("entityColor", "entityColorTES");
				t.rename("iris_vertexColor", "iris_vertexColorTES");
			}
		}
	}

	public static void patchEntityId(ShaderUnit unit, VanillaParameters parameters) {
		removeUniform(unit, ENTITY_ID_TYPE_INT, "entityId");
		removeUniform(unit, ENTITY_ID_TYPE_INT, "blockEntityId");
		removeUniform(unit, ENTITY_ID_TYPE_INT, "currentRenderedItemId");

		PatchShaderType type = parameters.type;
		Transformer t = unit.t;

		if (type == PatchShaderType.GEOMETRY) {
			unit.replaceReferences("entityId", "iris_entityInfo[0].x");
			unit.replaceReferences("blockEntityId", "iris_entityInfo[0].y");
			unit.replaceReferences("currentRenderedItemId", "iris_entityInfo[0].z");
		} else {
			unit.replaceReferences("entityId", "iris_entityInfo.x");
			unit.replaceReferences("blockEntityId", "iris_entityInfo.y");
			unit.replaceReferences("currentRenderedItemId", "iris_entityInfo.z");
		}

		if (type == PatchShaderType.VERTEX) {
			unit.declare(
					"flat out ivec3 iris_entityInfo;",
					"in ivec3 iris_Entity;");
			unit.prependMain("iris_entityInfo = iris_Entity;");
		} else if (type == PatchShaderType.TESS_CONTROL) {
			// TODO: passthrough behavior
			unit.declare(
					"flat out ivec3 iris_entityInfoTCS[];",
					"flat in ivec3 iris_entityInfo[];");
			unit.replaceReferences("iris_entityInfo", "iris_EntityInfo[gl_InvocationID]");
			unit.prependMain("iris_entityInfoTCS[gl_InvocationID] = iris_entityInfo[gl_InvocationID];");
		} else if (type == PatchShaderType.TESS_EVAL) {
			// TODO: passthrough behavior
			unit.declare(
					"flat out ivec3 iris_entityInfoTES;",
					"flat in ivec3 iris_entityInfoTCS[];");
			unit.prependMain("iris_entityInfoTES = iris_entityInfoTCS[0];");
			unit.replaceReferences("iris_entityInfo", "iris_EntityInfoTCS[0]");
		} else if (type == PatchShaderType.GEOMETRY) {
			// TODO: passthrough behavior
			String suffix = parameters.hasTesselation ? "TES" : "";
			unit.declare(
					"flat out ivec3 iris_entityInfoGS;",
					"flat in ivec3 iris_entityInfo" + suffix + "[];");
			unit.prependMain("iris_entityInfoGS = iris_entityInfo" + suffix + "[0];");
		} else if (type == PatchShaderType.FRAGMENT) {
			unit.declare("flat in ivec3 iris_entityInfo;");

			// Different output names avoid a collision in the geometry shader.
			if (parameters.hasGeometry) {
				t.rename("iris_entityInfo", "iris_EntityInfoGS");
			} else if (parameters.hasTesselation) {
				t.rename("iris_entityInfo", "iris_entityInfoTES");
			}
		}
	}

	/**
	 * Deletes "uniform <type> <name>;" when the source declares it. The source text
	 * is only used as a guard: the tree removal itself is TauMC's removeVariable.
	 */
	private static void removeUniform(ShaderUnit unit, String glslType, String name) {
		Pattern declaration = Pattern.compile(
				"\\buniform\\s+" + glslType + "\\s+" + Pattern.quote(name) + "\\s*;");
		if (declaration.matcher(unit.source).find()) {
			unit.t.removeVariable(name);
		}
	}
}