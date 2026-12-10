package fi.alavesa.scp049.pack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Adds the two SCP049 blocks (caption position and colour) to vanilla's {@code minecraft:core/text} shader.
 * <p>
 * Every block is inserted after a line that exists in the vanilla 26.3 shader; when such a line is missing or
 * appears twice the build fails with a message naming it. (A core shader that does not compile makes the client
 * drop every server pack, so a shader is never written on a guess.)
 * <p>
 * Minecraft runs only ONE copy of a core shader: the one in the topmost pack. Another plugin's pack that replaces
 * core/text (SCP079, Radio, IdCards...) and sits above this one takes the captions away; see the README.
 */
final class TextShader {

    private static final String CORE = "assets/minecraft/shaders/core/text.";
    private static final String V_INCLUDE_AFTER = "#include <minecraft:projection.glsl>\n";
    /** The last line of vanilla's main(): the hook replaces gl_Position and must not be overwritten afterwards. */
    private static final String V_CALL_AFTER = "texCoord0 = UV0;\n";
    private static final String F_INCLUDE_AFTER = "#include <minecraft:oit.glsl>\n";
    private static final String F_CALL_AFTER = "vec4 color = texColor * vertexColor * ColorModulator;\n";

    private TextShader() { }

    static void addTo(Map<String, byte[]> files, String vanillaVertex, String vanillaFragment) throws IOException {
        try {
            String vertex = insertAfter(vanillaVertex.replace("\r\n", "\n"), V_INCLUDE_AFTER,
                "// ===== SCP049 BEGIN =====\n#include <scp049:scp049_text_vertex.glsl>\n// ===== SCP049 END =====\n");
            vertex = insertAfter(vertex, V_CALL_AFTER,
                "    // ===== SCP049 BEGIN =====\n    scp049_text_vertex(Color);\n    // ===== SCP049 END =====\n");
            String fragment = insertAfter(vanillaFragment.replace("\r\n", "\n"), F_INCLUDE_AFTER,
                "// ===== SCP049 BEGIN =====\n#include <scp049:scp049_text_fragment.glsl>\n// ===== SCP049 END =====\n");
            fragment = insertAfter(fragment, F_CALL_AFTER,
                "    // ===== SCP049 BEGIN =====\n    color = scp049_text_fragment(color, texColor, vertexColor, ColorModulator);\n    // ===== SCP049 END =====\n");
            files.put(CORE + "vsh", vertex.getBytes(StandardCharsets.UTF_8));
            files.put(CORE + "fsh", fragment.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalStateException e) {
            throw new IOException("cannot add the caption shader to the bundled vanilla text shader: " + e.getMessage(), e);
        }
    }

    private static String insertAfter(String s, String anchor, String add) {
        int i = s.indexOf(anchor);
        if (i < 0) throw new IllegalStateException("line not found: " + anchor.trim());
        if (s.indexOf(anchor, i + 1) >= 0) throw new IllegalStateException("line found twice: " + anchor.trim());
        return s.substring(0, i + anchor.length()) + add + s.substring(i + anchor.length());
    }
}
