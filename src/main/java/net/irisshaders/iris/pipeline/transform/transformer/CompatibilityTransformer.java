package net.irisshaders.iris.pipeline.transform.transformer;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import net.irisshaders.iris.gl.IrisLimits;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import net.irisshaders.iris.gl.shader.ShaderType;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.ShaderUnit;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;

public class CompatibilityTransformer {
	static Logger LOGGER = LogManager.getLogger(CompatibilityTransformer.class);

	private static final ShaderType[] pipeline = { ShaderType.VERTEX, ShaderType.GEOMETRY, ShaderType.FRAGMENT };
	private static final String tagPrefix = "iris_template_";

	public static void transformEach(ShaderUnit unit, Parameters parameters) {
		Transformer t = unit.t;

		if (parameters.type == PatchShaderType.VERTEX) {
			// Sildurs: fix waving water disconnecting from other water blocks.
			// See https://github.com/IrisShaders/Iris/issues/509
			t.replaceExpression("fract(worldpos.y + 0.001)", "fract(worldpos.y + 0.01)",
					GLSLParser::postfix_expression);
		}

		// Remove unused functions. This can be helpful since some drivers don't do
		// some checks on unused functions, and bugs in unused code can be avoided this
		// way. (Unlike the glsl-transformer version this is transitive: functions that
		// are only called from removed functions are removed too.)
		t.removeUnusedFunctions();

		// Removes the const storage qualifier from declarations in functions that are
		// initialized with const parameters. Const parameters are immutable and can't
		// be used to initialize const declarations because those expect constant, not
		// just immutable, expressions. This varies between drivers and versions. It
		// also follows declarations that were made non-const this way.
		// See https://wiki.shaderlabs.org/wiki/Compiler_Behavior_Notes
		t.removeConstAssignment();

		// remove empty external declarations (";")
		t.mutateTree(root -> root.children.removeIf(child -> child instanceof GLSLParser.External_declarationContext
				&& ";".equals(child.getText())));
	}

	/**
	 * A numeric GLSL type (scalar, vector or matrix), parsed from its name.
	 */
	private static final class NumericType {
		final String name;
		final String scalarName;
		/** 0 = scalar, 1 = vector, 2 = matrix */
		final int dimension;
		/** vector length, or matrix column count */
		final int size;

		private NumericType(String name, String scalarName, int dimension, int size) {
			this.name = name;
			this.scalarName = scalarName;
			this.dimension = dimension;
			this.size = size;
		}

		static NumericType parse(String name) {
			switch (name) {
				case "float": case "int": case "uint": case "bool": case "double":
					return new NumericType(name, name, 0, 1);
				default:
					break;
			}
			String scalar;
			String rest;
			if (name.startsWith("dvec")) { scalar = "double"; rest = name.substring(4); }
			else if (name.startsWith("ivec")) { scalar = "int"; rest = name.substring(4); }
			else if (name.startsWith("uvec")) { scalar = "uint"; rest = name.substring(4); }
			else if (name.startsWith("bvec")) { scalar = "bool"; rest = name.substring(4); }
			else if (name.startsWith("vec")) { scalar = "float"; rest = name.substring(3); }
			else if (name.startsWith("dmat")) { scalar = "double"; rest = name.substring(4); }
			else if (name.startsWith("mat")) { scalar = "float"; rest = name.substring(3); }
			else return null;

			boolean matrix = name.contains("mat");
			if (rest.length() == 0 || rest.charAt(0) < '2' || rest.charAt(0) > '4') {
				return null;
			}
			if (matrix ? !rest.matches("[2-4](x[2-4])?") : rest.length() != 1) {
				return null;
			}
			return new NumericType(name, scalar, matrix ? 2 : 1, rest.charAt(0) - '0');
		}

		static NumericType of(GLSLParser.Single_declarationContext declaration) {
			GLSLParser.Type_specifier_nonarrayContext specifier = declaration.fully_specified_type()
					.type_specifier().type_specifier_nonarray();
			if (specifier == null || specifier.getChildCount() == 0) {
				return null;
			}
			return parse(specifier.getChild(0).getText());
		}

		String defaultScalar() {
			switch (scalarName) {
				case "int": return "0";
				case "uint": return "0u";
				case "bool": return "false";
				case "double": return "0.0lf";
				default: return "0.0";
			}
		}

		/** A statement that assigns the zero value of this type to the variable. */
		String initializer(String variable) {
			return variable + " = " + (dimension == 0 ? defaultScalar() : name + "(" + defaultScalar() + ")") + ";";
		}
	}

	/**
	 * Finds the in or out declarations of a stage, by name. "varying" counts as out
	 * in the vertex and geometry stages and as in in the fragment stage.
	 */
	private static Map<String, GLSLParser.Single_declarationContext> findDeclarations(
			ShaderUnit unit, ShaderType shaderType, boolean out) {
		// TreeMap so the generated code is stable
		Map<String, GLSLParser.Single_declarationContext> found = new TreeMap<>(
				unit.t.findQualifiers(out ? GLSLLexer.OUT : GLSLLexer.IN));
		boolean varyingCounts = out
				? (shaderType == ShaderType.VERTEX || shaderType == ShaderType.GEOMETRY)
				: shaderType == ShaderType.FRAGMENT;
		if (varyingCounts) {
			for (Map.Entry<String, GLSLParser.Single_declarationContext> entry : unit.t
					.findQualifiers(GLSLLexer.VARYING).entrySet()) {
				found.putIfAbsent(entry.getKey(), entry.getValue());
			}
		}
		return found;
	}

	/**
	 * Builds an "out" declaration out of an "in" declaration, copying all qualifiers
	 * but turning "in" into "out". ("varying" is left alone.) Note: this does not use
	 * Transformer#makeOutDeclaration since that one does a naive replace of "in" with
	 * "out", which breaks "varying".
	 */
	private static String outDeclarationFor(GLSLParser.Single_declarationContext inDeclaration, String name) {
		String type = ShaderPrinter.getFormattedShader(inDeclaration.fully_specified_type()).trim();
		return type.replaceFirst("\\bin\\b", "out") + " " + name + ";";
	}

	// does transformations that require cross-shader type data
	public static void transformGrouped(Map<PatchShaderType, ShaderUnit> units, Parameters parameters) {
		if (IrisLimits.VK_CONFORMANCE) {
			LayoutTransformer.transformGrouped(units, parameters);
		}

		/**
		 * find attributes that are declared as "in" in geometry or fragment but not
		 * declared as "out" in the previous stage. The missing "out" declarations for
		 * these attributes are added and initialized.
		 *
		 * It doesn't bother with array specifiers because they are only legal in
		 * geometry shaders, but then also only as an in declaration. The out
		 * declaration in the vertex shader is still just a single value. Missing out
		 * declarations in the geometry shader are also just normal.
		 *
		 * TODO:
		 * - fix issues where Iris' own declarations are detected and patched like
		 * iris_FogFragCoord if there are geometry shaders present
		 * - improved geometry shader support? They use funky declarations
		 */
		ShaderType prevType = null;
		for (ShaderType type : pipeline) {
			ShaderUnit current = units.get(PatchShaderType.fromGlShaderType(type)[0]);

			// skip stages without sources
			if (current == null) {
				continue;
			}

			// if the current type has sources but the previous one doesn't, set the
			// previous one and continue
			if (prevType == null) {
				prevType = type;
				continue;
			}

			ShaderUnit prev = units.get(PatchShaderType.fromGlShaderType(prevType)[0]);

			// test if the prefix tag is used for some reason
			if (prev.source.contains(tagPrefix)) {
				LOGGER.warn("The prefix tag " + tagPrefix + " is used in the shader, bailing compatibility transformation.");
				return;
			}

			// find out declarations. A value of null means "already patched".
			Map<String, NumericType> outDeclarations = new HashMap<>();
			for (Map.Entry<String, GLSLParser.Single_declarationContext> entry : findDeclarations(prev, prevType, true).entrySet()) {
				String name = entry.getKey();
				NumericType outType = NumericType.of(entry.getValue());
				if (outType != null && !name.startsWith("gl_")) {
					outDeclarations.put(name, outType);
				}
			}

			// add out declarations that are missing for in declarations
			for (Map.Entry<String, GLSLParser.Single_declarationContext> entry : findDeclarations(current, type, false).entrySet()) {
				String name = entry.getKey();
				GLSLParser.Single_declarationContext inDeclaration = entry.getValue();
				NumericType inType = NumericType.of(inDeclaration);
				if (inType == null || name.startsWith("gl_")) {
					continue;
				}

				// patch missing declarations with an initialization
				if (!outDeclarations.containsKey(name)) {
					// make sure the declared in is actually used
					if (!current.t.containsCall(name)) {
						continue;
					}

					// insert the new out declaration but copy over the type qualifiers, except for
					// the in/out qualifier
					prev.declare(outDeclarationFor(inDeclaration, name));

					// add the initializer to the main function
					prev.prependMain(inType.initializer(name));

					// update out declarations to prevent duplicates
					outDeclarations.put(name, null);

					LOGGER.warn("The in declaration '" + name + "' in the " + type.name()
							+ " shader is missing a corresponding out declaration in the previous stage "
							+ prevType.name() + " and has been compatibility-patched. See debugging.md for more information.");
					continue;
				}

				// patch mismatching declaration with a local variable and a cast
				// there is an out declaration for this in declaration, check if the types match
				NumericType outType = outDeclarations.get(name);

				// skip newly inserted out declarations
				if (outType == null) {
					continue;
				}

				// skip if the type matches, nothing has to be done
				if (inType.name.equals(outType.name)) {
					// if the types match but it's never assigned a value,
					// an initialization is added
					if (prev.t.containsCall(name)) {
						continue;
					}

					// add an initialization statement for this declaration
					prev.prependMain(inType.initializer(name));
					outDeclarations.put(name, null);
					continue;
				}

				// bail and warn on mismatching dimensionality
				if (outType.dimension != inType.dimension) {
					LOGGER.warn("The in declaration '" + name + "' in the " + type.name()
							+ " shader has a mismatching dimensionality (scalar/vector/matrix) with the out declaration in the previous stage "
							+ prevType.name() + " and could not be compatibility-patched. See debugging.md for more information.");
					continue;
				}

				boolean isVector = outType.dimension == 1;

				// Remove the original out declaration and move every use of it over to a
				// global variable of the old type, called iris_template_<name>. Then declare
				// the out again with the type the next stage wants, and cast the variable into
				// it at the very end of main.
				String newName = tagPrefix + name;
				prev.t.removeVariable(name);
				prev.t.rename(name, newName);

				// add a global variable with the new name and the old type
				prev.declare(outType.name + " " + newName + ";");

				// make the out declaration use the same type as the next stage
				prev.declare(outDeclarationFor(inDeclaration, name));

				// insert a statement at the end of the main function that sets the value of the
				// out declaration to the value of the global variable and does a type cast
				if (isVector && outType.size < inType.size) {
					prev.appendMain(name + " = " + inType.name + "(" + newName + ", vec4(0));");
				} else {
					prev.appendMain(name + " = " + inType.name + "(" + newName + ");");
				}

				// don't do the patch twice
				outDeclarations.put(name, null);

				LOGGER.warn("The out declaration '" + name + "' in the " + prevType.name()
						+ " shader has a different type " + outType.name
						+ " than the corresponding in declaration of type " + inType.name
						+ " in the following stage " + type.name() + " and has been compatibility-patched. See debugging.md for more information.");
			}

			prevType = type;
		}
	}
}
