package jp.omiyalab.trainlighting.assembly;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.JsonAdapter;
import net.minecraft.nbt.CompoundTag;

import java.lang.reflect.Type;
import java.util.Set;

/** Initial values for one bogey. The placed bogey owns edits made in loco-sound. */
@JsonAdapter(BogeyAudio.Reader.class)
record BogeyAudio(String rail, int rolling, int steam, int wind, int motor, int motorVolume,
                  String diesel, int dieselVolume, String horn, int hornVolume, int bell) {
    private static final Set<String> FIELDS = Set.of("rail", "rolling", "steam", "wind", "motor", "motorVolume",
            "diesel", "dieselVolume", "horn", "hornVolume", "bell");
    private static final Set<String> RAILS = Set.of("normal", "high_speed", "off");
    private static final Set<String> DIESELS = Set.of("off", "v12", "v16");
    private static final Set<String> HORNS = Set.of("off", "jp_electric", "jp_steam", "cn_electric", "cn_air",
            "us_ge", "us_emd", "us_steam", "de_steam", "uk_whistle", "uk_diesel");

    static final class Reader implements JsonDeserializer<BogeyAudio> {
        @Override
        public BogeyAudio deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
            if (!value.isJsonObject()) throw new JsonParseException("转向架 audio 必须是对象");
            var json = value.getAsJsonObject();
            for (var key : json.keySet()) {
                if (!FIELDS.contains(key)) throw new JsonParseException("未知转向架音效字段 audio." + key);
            }
            int motor = number(json, "motor", 0);
            if (motor > 18 || motor == 3 || motor == 4 || motor == 12)
                throw new JsonParseException("无效电机音色 audio.motor " + motor);
            String diesel = choice(json, "diesel", "off", DIESELS);
            if (motor != 0 && !diesel.equals("off"))
                throw new JsonParseException("电机与柴油机音效需使用不同转向架");
            return new BogeyAudio(choice(json, "rail", "normal", RAILS),
                    number(json, "rolling", 100), number(json, "steam", 0), number(json, "wind", 0),
                    motor, number(json, "motorVolume", 100), diesel, number(json, "dieselVolume", 80),
                    choice(json, "horn", "off", HORNS), number(json, "hornVolume", 85), number(json, "bell", 0));
        }

        private static int number(JsonObject json, String key, int fallback) {
            var value = json.get(key);
            if (value == null) return fallback;
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                try {
                    int n = value.getAsBigDecimal().intValueExact();
                    if (n >= 0 && n <= 100) return n;
                } catch (ArithmeticException | NumberFormatException ignored) {
                    // Report the field name for invalid numbers as well as out-of-range values.
                }
            }
            throw new JsonParseException("audio." + key + " 必须为 0–100 的整数");
        }

        private static String choice(JsonObject json, String key, String fallback, Set<String> values) {
            var value = json.get(key);
            if (value == null) return fallback;
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && values.contains(value.getAsString()))
                return value.getAsString();
            throw new JsonParseException("无效音效选项 audio." + key);
        }
    }

    CompoundTag settings() {
        var data = new CompoundTag();
        data.putInt("V16BogeyAudioVersion", 4);
        data.putIntArray("V16BogeyVolumes", new int[]{rolling, steam, wind, motorVolume});
        data.putBoolean("V16RollingEnabled", !rail.equals("off"));
        data.putBoolean("V16HighSpeedRail", rail.equals("high_speed"));
        data.putInt("V16MotorProfile", motor);

        var extra = new CompoundTag();
        extra.putInt("omiya_audio", 1);
        extra.putString("omiya_diesel", diesel);
        extra.putInt("omiya_diesel_volume", dieselVolume);
        extra.putString("omiya_horn", horn);
        extra.putInt("omiya_horn_volume", hornVolume);
        extra.putInt("omiya_bell", bell);
        var type = new CompoundTag();
        type.put("extra", extra);
        var options = new CompoundTag();
        options.put("type", type);
        data.put("options", options);
        return data;
    }
}
