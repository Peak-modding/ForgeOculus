package net.irisshaders.iris.pipeline.transform.transformer;

import net.irisshaders.iris.pipeline.transform.ShaderUnit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sodium / Embeddium chunk vertex helpers shared by the core and compatibility
 * Sodium paths. Port of the douira-based SodiumTransformer helpers
 * (replaceMidTexCoord, replaceMCEntity, injectVertInit).
 *
 * Declaration order: douira's BEFORE_DECLARATIONS injects each new declaration
 * ahead of the previous one, so its output is in reverse injection order. Here
 * the declarations are emitted in their final order directly. Anything that
 * reads a global is emitted after the global it reads.
 */
public final class SodiumVertexHelpers {
    private SodiumVertexHelpers() {
    }

    /**
     * Rewrites mc_midTexCoord into iris_MidTex, using the declared type.
     */
    public static void replaceMidTexCoord(ShaderUnit unit, float textureScale) {
        String type = declaredType(unit, "mc_midTexCoord");
        if (type == null || type.equals("bool")) {
            return;
        }

        unit.t.removeVariable("mc_midTexCoord");
        unit.replaceReferences("mc_midTexCoord", "iris_MidTex");

        String scale = String.valueOf(textureScale);
        String midTex = switch (type) {
            case "float" -> "float iris_MidTex = (mc_midTexCoord.x * " + scale + ");";
            case "vec2" -> "vec2 iris_MidTex = (mc_midTexCoord.xy * " + scale + ").xy;";
            case "vec3" -> "vec3 iris_MidTex = vec3(mc_midTexCoord.xy * " + scale + ", 0.0);";
            case "vec4" -> "vec4 iris_MidTex = vec4(mc_midTexCoord.xy * " + scale + ", 0.0, 1.0);";
            default -> throw new IllegalStateException(
                    "Somehow got a midTexCoord that is *above* 4 dimensions??? (" + type + ")");
        };

        // The attribute comes first so the line that reads it can follow it
        unit.declare("in vec2 mc_midTexCoord;");
        unit.declare(midTex);
    }

    /**
     * Rewrites mc_Entity into iris_Entity, using the declared type. A bool
     * declaration is left alone, like douira does.
     */
    public static void replaceMCEntity(ShaderUnit unit) {
        String type = declaredType(unit, "mc_Entity");
        if (type == null) {
            return;
        }

        unit.t.removeVariable("mc_Entity");
        unit.replaceReferences("mc_Entity", "iris_Entity");

        String entity = switch (type) {
            case "bool" -> null;
            case "float" -> "float iris_Entity = int(mc_Entity >> 1u) - 1;";
            case "vec2" -> "vec2 iris_Entity = vec2(int(mc_Entity >> 1u) - 1, mc_Entity & 1u);";
            case "vec3" -> "vec3 iris_Entity = vec3(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0);";
            case "vec4" -> "vec4 iris_Entity = vec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0.0, 1.0);";
            case "int", "uint" -> "uint iris_Entity = int(mc_Entity >> 1u) - 1;";
            case "ivec2" -> "ivec2 iris_Entity = ivec2(int(mc_Entity >> 1u) - 1, mc_Entity & 1u);";
            case "ivec3" -> "ivec3 iris_Entity = ivec3(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0);";
            case "ivec4" -> "ivec4 iris_Entity = ivec4(int(mc_Entity >> 1u) - 1, mc_Entity & 1u, 0, 1);";
            default -> throw new IllegalStateException("Got an invalid format mc_Entity (" + type + ").");
        };
        if (entity == null) {
            return;
        }

        unit.declare("in uint mc_Entity;");
        unit.declare(entity);
    }

    /**
     * Declares the chunk vertex attributes and helper functions, then calls
     * _vert_init() at the start of main. The attributes are emitted first, since
     * the helper block reads them.
     */
    public static void injectVertInit(ShaderUnit unit, boolean needsNormal) {
        if (needsNormal) {
            addIfNotExists(unit, "iris_Normal", "uint", "in");
        }
        addIfNotExists(unit, "a_LightAndData", "uvec4", "in");
        addIfNotExists(unit, "a_Color", "vec4", "in");
        addIfNotExists(unit, "a_TexCoord", "uvec2", "in");
        addIfNotExists(unit, "a_Position", "uvec2", "in");

        // translated from sodium's chunk_vertex.glsl
        unit.declare(
                "vec3 _vert_position;",
                "vec2 _vert_tex_diffuse_coord;",
                "vec2 _vert_tex_diffuse_coord_bias;",
                "vec2 _vert_tex_light_coord;",
                "vec4 _vert_color;",
                "const uint POSITION_BITS        = 20u;",
                "const uint POSITION_MAX_COORD   = 1u << POSITION_BITS;",
                "const uint TANGENT_W_BIT   = 16u;",
                "const uint POSITION_MAX_VALUE   = POSITION_MAX_COORD - 1u;",
                "const uint TEXTURE_BITS         = 15u;",
                "const uint TEXTURE_MAX_COORD    = 1u << TEXTURE_BITS;",
                "const uint TEXTURE_MAX_VALUE    = TEXTURE_MAX_COORD - 1u;",
                "const float VERTEX_SCALE = 32.0 / POSITION_MAX_COORD;",
                "const float VERTEX_OFFSET = -8.0;",
                "float mc_chunkFade;",
                "uint _draw_id;",
                "vec3 irs_Normal;",
                "vec4 irs_Tangent;",
                "const uint MATERIAL_USE_MIP_OFFSET = 0u;",
                """
                vec2 signNotZero(vec2 v) {
                    return vec2(v.x >= 0.0 ? 1.0 : -1.0,
                                v.y >= 0.0 ? 1.0 : -1.0);
                }
                """,
                """
                vec3 decodeOct24(uint packe) {
                    int sx = int(packe);
                    vec2 e = vec2((sx << 8) >> 20, (sx << 20) >> 20) * (1.0 / 2047.0);
    
                    vec3 v = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    
                    v.xy = (v.z >= 0.0) ? v.xy : (1.0 - abs(v.yx)) * signNotZero(v.xy);
    
                    return normalize(v);
                }
                """,
                """
                void onb_from_normal(in vec3 n, out vec3 t1, out vec3 t2) {
                    float s = n.z >= 0.0f ? 1.0f : -1.0f;
                    float a = -1.0f / (s + n.z);
                    float b = n.x * n.y * a;
                    t1 = vec3(1.0f + s * n.x * n.x * a, s * b, -s * n.x);
                    t2 = vec3(b, s + n.y * n.y * a, -n.y);
                }
                """,
                """
                vec2 decode_diamond(float p) {
                    float x = 1.0f - 4.0f * abs(p - 0.5f);
                    float y = (p >= 0.5f ? 1.0f : -1.0f) * (1.0f - abs(x));
                    return vec2(x, y);
                }
                """,
                """
                vec4 decode_diamond_tangent_with_sign(vec3 normal, int qByte, bool signPositive) {
                    vec3 t1, t2;
                    onb_from_normal(normal, t1, t2);
                    float d = float(qByte) / 256.0;
                    vec2 p = decode_diamond(d);
                    vec3 tang = normalize(p.x * t1 + p.y * t2);
                    return vec4(tang, signPositive ? 1.0 : -1.0);
                }
                """,
                """
                uvec3 _deinterleave_u20x3(uvec2 data) {
                    uvec3 hi = (uvec3(data.x) >> uvec3(0u, 10u, 20u)) & 0x3FFu;
                    uvec3 lo = (uvec3(data.y) >> uvec3(0u, 10u, 20u)) & 0x3FFu;
    
                    return (hi << 10u) | lo;
                }
                """,
                """
                vec2 _get_texcoord() {
                    return vec2(a_TexCoord & TEXTURE_MAX_VALUE) / float(TEXTURE_MAX_COORD);
                }
                """,
                """
                vec2 _get_texcoord_bias() {
                    return mix(vec2(-1.0), vec2(1.0), bvec2(a_TexCoord >> TEXTURE_BITS));
                }
                """,
                """
                float _material_mip_bias(uint material) {
                    return ((material >> MATERIAL_USE_MIP_OFFSET) & 1u) != 0u ? 0.0f : -4.0f;
                }
                """,
                "uniform int iris_CurrentTime;",
                "uniform float chunkFadeTimeInv;",
                """
                layout(std140) uniform iris_ChunkData {
                    ivec4 u_chunkFades[64]; // Packing into ivec4 is needed to avoid wasting 3KB...
                };
                """,
                """
                void _vert_init() {
                    _vert_position = ((_deinterleave_u20x3(a_Position) * VERTEX_SCALE) + VERTEX_OFFSET);
                    _vert_tex_diffuse_coord = _get_texcoord();
                    _vert_tex_diffuse_coord_bias = _get_texcoord_bias();
                    _vert_tex_light_coord = vec2(a_LightAndData.xy);
                    _vert_color = a_Color;
                    """ + (needsNormal ? """
			    irs_Normal = decodeOct24(iris_Normal);
			    irs_Tangent = decode_diamond_tangent_with_sign(irs_Normal, (int(iris_Normal >> 24u)), (a_LightAndData.z & 1u) != 0u);
			    """ : "") + """
			    _draw_id = a_LightAndData[3];
			    int chunkFade = u_chunkFades[int(_draw_id) >> 2][int(_draw_id) & 3];
			    float fade = clamp(float(iris_CurrentTime - chunkFade) * chunkFadeTimeInv, 0.0, 1.0);
			    mc_chunkFade = (chunkFade < 0) ? 1.0 : fade;
			}
			""",
                """
                uvec3 _get_relative_chunk_coord(uint pos) {
                    // Packing scheme is defined by LocalSectionIndex
                    return uvec3(pos) >> uvec3(5u, 0u, 2u) & uvec3(7u, 3u, 7u);
                }
                """,
                """
                vec3 _get_draw_translation(uint pos) {
                    return _get_relative_chunk_coord(pos) * vec3(16.0f);
                }
                """);

        unit.prependMain("_vert_init();");
    }

    private static void addIfNotExists(ShaderUnit unit, String name, String glslType, String storage) {
        CommonTransformer.addIfNotExists(unit, name, glslType, storage);
    }

    /**
     * The declared GLSL type of an in / attribute declaration of the given name,
     * or null when the source doesn't declare it. Used as a guard before tree removal.
     */
    private static String declaredType(ShaderUnit unit, String name) {
        Matcher m = Pattern.compile("\\b(?:in|attribute)\\s+(\\w+)\\s+" + Pattern.quote(name) + "\\s*;")
                .matcher(unit.source);
        return m.find() ? m.group(1) : null;
    }
}