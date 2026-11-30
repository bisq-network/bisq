import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Properties;

class TranslationDelta {
    private static Properties read(String path) throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(path))) {
            properties.load(reader);
        }
        return properties;
    }

    private static String digest(String value) throws NoSuchAlgorithmException {
        var hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    // Emit only changed Git entries that are safe to upload. An empty file means
    // no still-current changes from this push remain to upload.
    public static void main(String[] args) throws IOException, NoSuchAlgorithmException {
        if (args.length == 3 && "--compare-source".equals(args[0])) {
            var expected = read(args[1]);
            if (expected.isEmpty()) throw new IOException("English source contains no entries");
            System.out.println(expected.equals(read(args[2])) ? "equal" : "different");
            return;
        }
        if (args.length != 6 && args.length != 8) {
            throw new IllegalArgumentException("Expected delta files and optionally reviewed decisions and locale");
        }
        var before = read(args[0]);
        var after = read(args[1]);
        var beforeSource = read("before-source.properties");
        var source = read(args[2]);
        var remoteSource = read(args[3]);
        var remote = read(args[4]);
        var latestSource = read("tip-source.properties");
        var latestTranslation = read("tip-locale.properties");
        var reviewed = args.length == 8 ? read(args[6]) : new Properties();
        String localePrefix = args.length == 8 ? args[7] + "." : "";
        var delta = new Properties();
        for (String key : after.stringPropertyNames()) {
            String oldValue = before.getProperty(key);
            String value = after.getProperty(key);
            if (value.equals(oldValue)) continue;
            String english = source.getProperty(key);
            if (!value.equals(latestTranslation.getProperty(key)) ||
                    !Objects.equals(english, latestSource.getProperty(key))) {
                continue; // A later commit owns this key, even if it reverted our change.
            }
            if (english == null || !english.equals(remoteSource.getProperty(key))) {
                throw new IOException("Transifex source differs from the merged English for " + key);
            }
            String current = remote.getProperty(key);
            String decision = reviewed.getProperty(localePrefix + key);
            if (decision != null && !decision.equals("empty")) {
                if (current == null || !decision.equals(digest(current))) {
                    throw new IOException("The reviewed Transifex value has changed for " + key);
                }
                continue; // Preserve this reviewed online translation exactly.
            }
            if (value.equals(current)) continue;
            boolean untranslated = current == null || current.isEmpty();
            // onlytranslated may export a blank instead of omitting an untranslated key.
            boolean firstTranslation = untranslated &&
                    (oldValue == null || oldValue.equals(beforeSource.getProperty(key)));
            boolean expected = decision != null ? untranslated : Objects.equals(oldValue, current) || firstTranslation;
            if (value.isEmpty() || !expected) {
                throw new IOException("Reconcile the Git and Transifex translations for " + key);
            }
            delta.setProperty(key, value);
        }
        try (var writer = Files.newBufferedWriter(Path.of(args[5]))) {
            if (!delta.isEmpty()) delta.store(writer, null);
        }
    }
}
