package fi.alavesa.scp049.bbmodel;

import fi.alavesa.scp049.util.Png;

import java.util.Base64;

/** A tiny Blockbench project for the tests. */
final class TestModels {

    private TestModels() { }

    static String png() {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(Png.encode(1, 1, new int[] {0xFFFFFFFF}));
    }

    /**
     * root (pivot 0,0,0) > arm (pivot 0,8,0) > hand (pivot 0,16,0); one 2x2x2 cube per bone; locator "eye" in the hand;
     * animation "spin": arm rotates 0 -> 90 about z over 1 s, root moves 0 -> 16 px along x over 1 s.
     */
    static String model(String formatVersion) {
        return """
            {"meta":{"format_version":"%s","model_format":"free"},
             "resolution":{"width":16,"height":16},
             "textures":[{"name":"t.png","uv_width":16,"uv_height":16,"source":"%s","id":"0"}],
             "elements":[
               {"name":"c_root","type":"cube","uuid":"e1","from":[-1,0,-1],"to":[1,2,1],"origin":[0,0,0],"faces":{"north":{"uv":[0,0,2,2],"texture":0},"up":{"uv":[0,0,2,2],"texture":0}}},
               {"name":"c_arm","type":"cube","uuid":"e2","from":[-1,8,-1],"to":[1,10,1],"origin":[0,8,0],"rotation":[0,45,0],"faces":{"north":{"uv":[0,0,2,2],"texture":0}}},
               {"name":"c_hidden","type":"cube","uuid":"e3","visibility":false,"from":[0,0,0],"to":[1,1,1],"faces":{"north":{"uv":[0,0,1,1],"texture":0}}},
               {"name":"c_hand","type":"cube","uuid":"e4","from":[-1,16,-1],"to":[1,18,1],"box_uv":true,"uv_offset":[0,0],"faces":{"north":{"uv":[0,0,2,2],"texture":0}}},
               {"name":"eye","type":"locator","uuid":"e5","from":[0,17,0]},
               {"name":"a_mesh","type":"mesh","uuid":"e6"}
             ],
             "outliner":[
               {"name":"root","uuid":"g1","origin":[0,0,0],"rotation":[0,0,0],"children":["e1",
                 {"name":"arm","uuid":"g2","origin":[0,8,0],"rotation":[0,0,0],"children":["e2",
                   {"name":"hand","uuid":"g3","origin":[0,16,0],"rotation":[0,0,0],"children":["e4","e5"]}]}]},
               "e3"
             ],
             "animations":[
               {"name":"spin","length":1,"loop":"loop","animators":{
                 "g2":{"name":"arm","type":"bone","keyframes":[
                   {"channel":"rotation","time":0,"interpolation":"linear","data_points":[{"x":0,"y":0,"z":0}]},
                   {"channel":"rotation","time":1,"interpolation":"linear","data_points":[{"x":0,"y":0,"z":90}]}]},
                 "g1":{"name":"root","type":"bone","keyframes":[
                   {"channel":"position","time":0,"data_points":[{"x":0,"y":0,"z":0}]},
                   {"channel":"position","time":1,"data_points":[{"x":"8*2","y":"0","z":"1+1-2"}]},
                   {"channel":"position","time":0.5,"data_points":[{"x":"query.anim_time","y":0,"z":0}]}]}}}
             ]}
            """.formatted(formatVersion, png());
    }
}
