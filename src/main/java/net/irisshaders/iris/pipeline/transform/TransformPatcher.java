package net.irisshaders.iris.pipeline.transform;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.irisshaders.iris.gl.blending.AlphaTest;
import net.irisshaders.iris.gl.shader.ShaderCompileException;
import net.irisshaders.iris.gl.state.ShaderAttributeInputs;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.helpers.Tri;
import net.irisshaders.iris.pipeline.transform.parameter.ComputeParameters;
import net.irisshaders.iris.pipeline.transform.parameter.DHParameters;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.pipeline.transform.parameter.SodiumParameters;
import net.irisshaders.iris.pipeline.transform.parameter.TextureStageParameters;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import net.irisshaders.iris.pipeline.transform.transformer.CommonTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.CompatibilityTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.CompositeTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.DHGenericTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.DHTerrainTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.SodiumTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.TextureTransformer;
import net.irisshaders.iris.pipeline.transform.transformer.VanillaTransformer;
import net.irisshaders.iris.shaderpack.texture.TextureStage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The transform patcher (triforce 2), running on TauMC's glsl-transformation-lib.
 *
 * The TransformPatcher does caching on the source string and associated
 * parameters. For this to work, all objects contained in a parameter must have
 * an equals method and they must never be changed after having been used for
 * patching. Since the cache also contains the source string, it doesn't need to
 * be disabled when developing shaderpacks. However, when changes are made to
 * the patcher, the cache should be disabled with {@link #useCache}.
 *
 * NOTE: This patcher expects (and ensures) that the string doesn't contain any
 * (!) preprocessor directives. The only allowed ones are #version, #extension
 * and #pragma. If any other directive appears in the string, it will throw.
 */
public class TransformPatcher {
	static final Logger LOGGER = LogManager.getLogger(TransformPatcher.class);

	private static final boolean useCache = true;
	private static final Map<CacheKey, Map<PatchShaderType, String>> cache = Collections.synchronizedMap(
		new LinkedHashMap<CacheKey, Map<PatchShaderType, String>>(64, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<CacheKey, Map<PatchShaderType, String>> eldest) {
				return size() > 400;
			}
		});

	// Matches comments so they don't trigger the iris_ check below.
	private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
	private static final Pattern INTERNAL_NAMES = Pattern.compile("\\b(?:iris_\\w*|irisMain\\w*|moj_import\\w*)");

	private static class CacheKey {
		final Parameters parameters;
		final String vertex;
		final String geometry;
		final String tessControl;
		final String tessEval;
		final String fragment;
		final String compute;

		CacheKey(Parameters parameters, String vertex, String geometry, String tessControl,
				 String tessEval, String fragment) {
			this.parameters = parameters;
			this.vertex = vertex;
			this.geometry = geometry;
			this.tessControl = tessControl;
			this.tessEval = tessEval;
			this.fragment = fragment;
			this.compute = null;
		}

		CacheKey(Parameters parameters, String compute) {
			this.parameters = parameters;
			this.vertex = null;
			this.geometry = null;
			this.tessControl = null;
			this.tessEval = null;
			this.fragment = null;
			this.compute = compute;
		}

		@Override
		public int hashCode() {
			return Objects.hash(parameters, vertex, geometry, tessControl, tessEval, fragment, compute);
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) return true;
			if (obj == null || getClass() != obj.getClass()) return false;
			CacheKey other = (CacheKey) obj;
			return Objects.equals(parameters, other.parameters)
				&& Objects.equals(vertex, other.vertex)
				&& Objects.equals(geometry, other.geometry)
				&& Objects.equals(tessControl, other.tessControl)
				&& Objects.equals(tessEval, other.tessEval)
				&& Objects.equals(fragment, other.fragment)
				&& Objects.equals(compute, other.compute);
		}
	}

	/** Checks for illegal references to internal Iris shader interfaces. */
	private static void checkInternalNames(String source) {
		Matcher matcher = INTERNAL_NAMES.matcher(COMMENTS.matcher(source).replaceAll(" "));
		if (matcher.find()) {
			throw new IllegalStateException(
				"Detected a potential reference to unstable and internal Iris shader interfaces (iris_, irisMain and moj_import). This isn't currently supported. Violation: "
					+ matcher.group() + ". See debugging.md for more information.");
		}
	}

	private static Map<PatchShaderType, String> transformInternal(
		String name,
		Map<PatchShaderType, String> inputs,
		Parameters parameters) {
		try {
			parameters.name = name;

			EnumMap<PatchShaderType, ShaderUnit> units = new EnumMap<>(PatchShaderType.class);
			for (Map.Entry<PatchShaderType, String> entry : inputs.entrySet()) {
				if (entry.getValue() != null) {
					units.put(entry.getKey(), ShaderUnit.parse(entry.getValue()));
				}
			}

			for (Map.Entry<PatchShaderType, ShaderUnit> entry : units.entrySet()) {
				PatchShaderType type = entry.getKey();
				ShaderUnit unit = entry.getValue();
				unit.setStage(entry.getKey());
				parameters.type = type;

				checkInternalNames(unit.source);

				// Force core profile semantics for modern patching paths
				// (TauMC does not rewrite the #version profile token itself; we only
				// track it and apply core-style renames / injections.)
				boolean isLines = parameters.patch == Patch.VANILLA && ((VanillaParameters) parameters).isLines();
				boolean core = unit.isCore() || parameters.patch == Patch.COMPUTE || isLines;

				switch (parameters.patch) {
					case COMPOSITE -> CompositeTransformer.transform(unit, parameters, core);
					case EMBEDDIUM -> SodiumTransformer.transform(unit, (SodiumParameters) parameters, core);
					case VANILLA -> VanillaTransformer.transform(unit, (VanillaParameters) parameters, core);
					case DH_TERRAIN -> DHTerrainTransformer.transform(unit, parameters, core);
					case DH_GENERIC -> DHGenericTransformer.transform(unit, parameters, core);
					case COMPUTE -> {
						// compute shaders are always core
						CommonTransformer.transform(unit, parameters, true);
					}
					default -> throw new UnsupportedOperationException("Unknown patch type: " + parameters.patch);
				}

				TextureTransformer.transform(unit, parameters.getTextureStage(), parameters.getTextureMap());
				CompatibilityTransformer.transformEach(unit, parameters);
			}

			// grouped transformations across stages
			CompatibilityTransformer.transformGrouped(units, parameters);

			// parameters.type was changed while transforming and is part of some
			// callers' expectations; clear it so the cache key stays stable
			parameters.type = null;

			EnumMap<PatchShaderType, String> result = new EnumMap<>(PatchShaderType.class);
			for (Map.Entry<PatchShaderType, ShaderUnit> entry : units.entrySet()) {
				result.put(entry.getKey(), entry.getValue().print());
			}
			return result;
		} catch (RuntimeException e) {
			throw new ShaderCompileException(name, e);
		}
	}

	private static Map<PatchShaderType, String> transform(String name,
														  String vertex, String geometry,
														  String tessControl, String tessEval, String fragment,
														  Parameters parameters) {
		if (vertex == null && geometry == null && tessControl == null && tessEval == null && fragment == null) {
			return null;
		}

		CacheKey key = null;
		Map<PatchShaderType, String> result = null;
		if (useCache) {
			key = new CacheKey(parameters, vertex, geometry, tessControl, tessEval, fragment);
			result = cache.get(key);
		}

		if (result == null) {
			EnumMap<PatchShaderType, String> inputs = new EnumMap<>(PatchShaderType.class);
			inputs.put(PatchShaderType.VERTEX, vertex);
			inputs.put(PatchShaderType.GEOMETRY, geometry);
			inputs.put(PatchShaderType.TESS_CONTROL, tessControl);
			inputs.put(PatchShaderType.TESS_EVAL, tessEval);
			inputs.put(PatchShaderType.FRAGMENT, fragment);

			result = transformInternal(name, inputs, parameters);
			if (useCache) {
				cache.put(key, result);
			}
		}
		return result;
	}

	private static Map<PatchShaderType, String> transformCompute(String name, String compute, Parameters parameters) {
		if (compute == null) {
			return null;
		}

		CacheKey key = null;
		Map<PatchShaderType, String> result = null;
		if (useCache) {
			key = new CacheKey(parameters, compute);
			result = cache.get(key);
		}

		if (result == null) {
			EnumMap<PatchShaderType, String> inputs = new EnumMap<>(PatchShaderType.class);
			inputs.put(PatchShaderType.COMPUTE, compute);

			result = transformInternal(name, inputs, parameters);
			if (useCache) {
				cache.put(key, result);
			}
		}
		return result;
	}

	// -------------------------------------------------------------------------
	// Public entry points (same signatures as the modern Iris TransformPatcher)
	// -------------------------------------------------------------------------

	public static Map<PatchShaderType, String> patchVanilla(
		String name, String vertex, String geometry, String tessControl, String tessEval, String fragment,
		AlphaTest alpha, boolean isLines,
		boolean hasChunkOffset,
		ShaderAttributeInputs inputs,
		Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		return transform(name, vertex, geometry, tessControl, tessEval, fragment,
			new VanillaParameters(Patch.VANILLA, textureMap, alpha, isLines, hasChunkOffset, inputs,
				geometry != null, tessControl != null || tessEval != null));
	}

	public static Map<PatchShaderType, String> patchDHTerrain(
		String name, String vertex, String tessControl, String tessEval, String geometry, String fragment,
		Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		return transform(name, vertex, geometry, tessControl, tessEval, fragment,
			new DHParameters(Patch.DH_TERRAIN, textureMap));
	}

	public static Map<PatchShaderType, String> patchDHGeneric(
		String name, String vertex, String tessControl, String tessEval, String geometry, String fragment,
		Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		return transform(name, vertex, geometry, tessControl, tessEval, fragment,
			new DHParameters(Patch.DH_GENERIC, textureMap));
	}

	public static Map<PatchShaderType, String> patchSodium(String name, String vertex, String geometry,
														   String tessControl, String tessEval, String fragment,
														   AlphaTest alpha,
														   Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		return transform(name, vertex, geometry, tessControl, tessEval, fragment,
			new SodiumParameters(Patch.EMBEDDIUM, textureMap, alpha));
	}

	public static Map<PatchShaderType, String> patchComposite(
		String name, String vertex, String geometry, String fragment,
		TextureStage stage,
		Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		return transform(name, vertex, geometry, null, null, fragment,
			new TextureStageParameters(Patch.COMPOSITE, stage, textureMap));
	}

	public static String patchCompute(
		String name, String compute,
		TextureStage stage,
		Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		Map<PatchShaderType, String> result = transformCompute(name, compute,
			new ComputeParameters(Patch.COMPUTE, stage, textureMap));
		return result == null ? null : result.get(PatchShaderType.COMPUTE);
	}
}
