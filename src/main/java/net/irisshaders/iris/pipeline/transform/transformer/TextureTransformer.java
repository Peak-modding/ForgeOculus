package net.irisshaders.iris.pipeline.transform.transformer;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.helpers.Tri;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.shaderpack.texture.TextureStage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

/**
 * Renames sampler uniforms according to the texture map for the active stage.
 *
 * A rename only happens when the declared sampler type matches the texture type
 * the pack asked for, as douira's version does. Without that check, a pack that
 * binds colortex0 as a TEXTURE_3D (Photon does, for its worley noise) would have
 * the scene sampler in the final pass renamed to the 3D texture, and the pass
 * would sample the wrong image.
 */
public class TextureTransformer {
	private static final Logger LOGGER = LogManager.getLogger("IrisTransform");

	public static void transform(
			ShaderUnit unit,
			TextureStage stage,
			Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		if (textureMap == null || textureMap.isEmpty()) {
			return;
		}

		Transformer t = unit.t;
		Map<String, GLSLParser.Single_declarationContext> uniforms = t.findQualifiers(GLSLLexer.UNIFORM);

		textureMap.forEach((key, replacement) -> {
			if (key.third() != stage) {
				return;
			}
			String name = key.first();
			TextureType expected = key.second();
			GLSLParser.Single_declarationContext decl = uniforms.get(name);
			if (decl == null) {
				return;
			}

			String declared = decl.fully_specified_type().type_specifier().getText().toLowerCase();
			if (!matches(expected, declared)) {
				LOGGER.warn("[texture] not renaming {} to {}: declared {} but the pack asks for {}",
						name, replacement, declared, expected);
				return;
			}
			t.rename(name, replacement);
		});
	}

	/**
	 * Whether a GLSL sampler type name (lowercase, e.g. "sampler2d") is the sampler
	 * for the given texture type. Float, integer and unsigned variants all count.
	 */
	private static boolean matches(TextureType expected, String declared) {
		String base = declared;
		if (base.startsWith("isampler") || base.startsWith("usampler")) {
			base = "sampler" + base.substring("isampler".length());
		}
		return switch (expected) {
			case TEXTURE_1D -> base.equals("sampler1d");
			case TEXTURE_RECTANGLE -> base.equals("sampler2drect");
			case TEXTURE_2D -> base.equals("sampler2d");
			case TEXTURE_3D -> base.equals("sampler3d");
		};
	}
}