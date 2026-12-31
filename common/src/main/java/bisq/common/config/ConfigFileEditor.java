package bisq.common.config;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.google.common.annotations.VisibleForTesting;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;

import static java.util.stream.Collectors.toList;

public class ConfigFileEditor {

    private static final Logger log = (Logger) LoggerFactory.getLogger(ConfigFileEditor.class);

    private final File file;
    private final ConfigFileReader reader;

    public ConfigFileEditor(File file) {
        this.file = file;
        this.reader = new ConfigFileReader(file);
    }

    /**
     * @return the arguments which the file gives the option, one for each line which sets it. The options of a run
     * do not tell this, as the command line can set them as well.
     */
    public List<String> getOptionArgs(String name) {
        if (!file.exists())
            return List.of();

        return reader.getOptionLines().stream()
                .map(ConfigFileOption::parse)
                .filter(option -> option.name.equals(name))
                .map(option -> option.arg)
                .filter(Objects::nonNull)
                .collect(toList());
    }

    public void setOption(String name) {
        setOption(name, null);
    }

    public void setOption(String name, String arg) {
        tryCreate(file);
        List<String> lines = reader.getLines();
        List<String> newLines = new ArrayList<>();
        boolean fileAlreadyContainsTargetOption = false;
        for (String line : lines) {
            if (ConfigFileOption.isOption(line)) {
                ConfigFileOption existingOption = ConfigFileOption.parse(line);
                if (existingOption.name.equals(name)) {
                    fileAlreadyContainsTargetOption = true;
                    if (!Objects.equals(existingOption.arg, arg)) {
                        ConfigFileOption newOption = new ConfigFileOption(name, arg);
                        newLines.add(newOption.toString());
                        log.warn("Overwrote existing config file option '{}' as '{}'", existingOption, newOption);
                        continue;
                    }
                }
            }
            newLines.add(line);
        }
        if (!fileAlreadyContainsTargetOption)
            newLines.add(new ConfigFileOption(name, arg).toString());
        write(lines, newLines);
    }

    public void clearOption(String name) {
        if (!file.exists())
            return;

        List<String> lines = reader.getLines();
        List<String> newLines = new ArrayList<>();
        for (String line : lines) {
            if (ConfigFileOption.isOption(line)) {
                ConfigFileOption option = ConfigFileOption.parse(line);
                if (option.name.equals(name)) {
                    log.debug("Cleared existing config file option '{}'", option);
                    continue;
                }
            }
            newLines.add(line);
        }
        write(lines, newLines);
    }

    // A failed write must not lose the options of the file, so a complete temporary file replaces it. A file which
    // cannot be replaced, such as a mounted one or one in a directory of another user, is overwritten instead.
    private void write(List<String> lines, List<String> newLines) {
        if (newLines.equals(lines))
            return;

        try {
            // The file to which a symbolic link points
            Path target = file.toPath().toRealPath();
            Path directory = target.getParent();
            // The write to a read-only file fails. The user does not want it to be changed.
            if (!Files.isWritable(target) || !Files.isWritable(directory)) {
                overwrite(target, lines, newLines);
                return;
            }

            Path tempFile = Files.createTempFile(directory, target.getFileName() + ".", ".tmp");
            try {
                writeLines(tempFile, newLines);
                try {
                    copyPermissions(target, tempFile);
                    move(tempFile, target);
                } catch (IOException ex) {
                    log.warn("Config file '{}' cannot be replaced. It is overwritten. {}", target, ex.toString());
                    overwrite(target, lines, newLines);
                }
            } finally {
                deleteTempFile(tempFile);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void overwrite(Path target, List<String> lines, List<String> newLines) throws IOException {
        try {
            writeLines(target, newLines);
        } catch (IOException ex) {
            // The failed write can have emptied the file
            writeLines(target, lines);
            throw ex;
        }
    }

    private void writeLines(Path path, List<String> lines) throws IOException {
        PrintWriter writer = newWriter(path.toFile());
        try (writer) {
            lines.forEach(writer::println);
        }
        // After the close, as a file system can report a failed write only then
        checkWritten(writer);
    }

    // Only the user can read a temporary file, but the config file can be shared, for example with a group
    @VisibleForTesting
    void copyPermissions(Path source, Path target) throws IOException {
        if (!source.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        PosixFileAttributes attributes = readAttributes(source);
        PosixFileAttributes newAttributes = readAttributes(target);
        if (!attributes.owner().equals(newAttributes.owner()) || !attributes.group().equals(newAttributes.group())) {
            throw new IOException("A new file would belong to another user or group");
        }
        Files.setPosixFilePermissions(target, attributes.permissions());
    }

    @VisibleForTesting
    PosixFileAttributes readAttributes(Path path) throws IOException {
        return Files.readAttributes(path, PosixFileAttributes.class);
    }

    private static void deleteTempFile(Path tempFile) {
        try {
            Files.deleteIfExists(tempFile);
        } catch (IOException ex) {
            log.warn("Could not remove temporary config file '{}'", tempFile, ex);
        }
    }

    @VisibleForTesting
    PrintWriter newWriter(File target) throws FileNotFoundException {
        return new PrintWriter(target);
    }

    @VisibleForTesting
    void move(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    // A PrintWriter does not throw if a write fails, for example on a full disk
    private void checkWritten(PrintWriter writer) throws IOException {
        if (writer.checkError()) {
            throw new IOException("Config file " + file + " could not be written");
        }
    }

    private void tryCreate(File file) {
        try {
            if (file.createNewFile())
                log.info("Created config file '{}'", file);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
