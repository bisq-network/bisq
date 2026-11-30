import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

    // Emit only changed Git entries that are safe to upload. An empty file means
    // no still-current changes from this push remain to upload.
    public static void main(String[] args) throws IOException {
        if (args.length == 3 && "--compare-source".equals(args[0])) {
            var expected = read(args[1]);
            if (expected.isEmpty()) throw new IOException("English source contains no entries");
            System.out.println(expected.equals(read(args[2])) ? "equal" : "different");
            return;
        }
        var before = read(args[0]);
        var after = read(args[1]);
        var beforeSource = read("before-source.properties");
        var source = read(args[2]);
        var remoteSource = read(args[3]);
        var remote = read(args[4]);
        var latestSource = read("tip-source.properties");
        var latestTranslation = read("tip-locale.properties");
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
            if (value.equals(current)) continue;
            // A default Transifex download can put the English fallback in Git.
            boolean untranslatedFallback = current == null && Objects.equals(oldValue, beforeSource.getProperty(key));
            if (value.isEmpty() || !(Objects.equals(oldValue, current) || untranslatedFallback)) {
                throw new IOException("Reconcile the Git and Transifex translations for " + key);
            }
            delta.setProperty(key, value);
        }
        try (var writer = Files.newBufferedWriter(Path.of(args[5]))) {
            if (!delta.isEmpty()) delta.store(writer, null);
        }
    }
}
