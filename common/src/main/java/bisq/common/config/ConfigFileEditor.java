package bisq.common.config;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;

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

    // The file is emptied before it is written again, so it is left alone if nothing changes
    private void write(List<String> lines, List<String> newLines) {
        if (newLines.equals(lines))
            return;

        PrintWriter writer;
        try {
            writer = newWriter();
        } catch (FileNotFoundException ex) {
            throw new UncheckedIOException(ex);
        }
        try (writer) {
            newLines.forEach(writer::println);
        }
        // After the close, as a file system can report a failed write only then
        checkWritten(writer);
    }

    @VisibleForTesting
    PrintWriter newWriter() throws FileNotFoundException {
        return new PrintWriter(file);
    }

    // A PrintWriter does not throw if a write fails, for example on a full disk
    private void checkWritten(PrintWriter writer) {
        if (writer.checkError()) {
            throw new UncheckedIOException(new IOException("Config file " + file + " could not be written"));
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
