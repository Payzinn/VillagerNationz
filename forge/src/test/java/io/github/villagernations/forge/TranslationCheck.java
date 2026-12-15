package io.github.villagernations.forge;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Build-time verification using the JSON reader already on the Forge classpath. */
public final class TranslationCheck {
    private static final Pattern PLACEHOLDER = Pattern.compile("%%|%[1-9][0-9]*\\$s");
    private static final Pattern KEY = Pattern.compile("\"((?:message|config)\\.villagernations\\.[a-z0-9_.]+)\"");

    public static void main(String[] args) throws IOException {
        var languages = Path.of(args[0]);
        var english = read(languages.resolve("en_us.json"));
        var russian = read(languages.resolve("ru_ru.json"));
        if (english.isEmpty() || !english.equals(russian)) {
            throw new IllegalStateException("Translation keys or placeholder signatures differ");
        }
        try (var sources = Files.walk(Path.of(args[1]))) {
            for (var file : sources.filter(p -> p.toString().endsWith(".java")).toList()) {
                var matcher = KEY.matcher(Files.readString(file));
                while (matcher.find()) {
                    if (!english.containsKey(matcher.group(1))) {
                        throw new IllegalStateException("Missing translation: " + matcher.group(1));
                    }
                }
            }
        }
    }

    private static Map<String, List<String>> read(Path file) throws IOException {
        var signatures = new TreeMap<String, List<String>>();
        try (var json = new JsonReader(Files.newBufferedReader(file))) {
            json.beginObject();
            while (json.hasNext()) {
                String key = json.nextName();
                if (key.isBlank() || signatures.containsKey(key) || json.peek() != JsonToken.STRING) {
                    throw new IllegalStateException("Invalid or duplicate key in " + file.getFileName());
                }
                String text = json.nextString();
                if (text.isBlank() || PLACEHOLDER.matcher(text).replaceAll("").contains("%")) {
                    throw new IllegalStateException("Empty or malformed translation: " + key);
                }
                var args = new ArrayList<String>();
                var matcher = PLACEHOLDER.matcher(text);
                while (matcher.find()) args.add(matcher.group());
                Collections.sort(args);
                signatures.put(key, args);
            }
            json.endObject();
            if (json.peek() != JsonToken.END_DOCUMENT) throw new IllegalStateException("Trailing JSON");
        }
        return signatures;
    }
}
