package bisq.common.config;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ConfigFileEditorTests {

    @TempDir
    Path tempDir;

    private File file;
    private PrintWriter writer;
    private ConfigFileReader reader;
    private ConfigFileEditor editor;

    @BeforeEach
    public void setUp() throws IOException {
        file = tempDir.resolve("bisq.properties").toFile();
        assertTrue(file.createNewFile());
        reader = new ConfigFileReader(file);
        editor = new ConfigFileEditor(file);
        writer = new PrintWriter(file);
    }

    // Windows cannot delete the temporary directory while the file is open
    @AfterEach
    public void tearDown() {
        writer.close();
    }

    @Test
    public void whenFileDoesNotExist_thenSetOptionCreatesItAndAppendsOneLine() {
        writer.close();
        assertTrue(file.delete());

        editor.setOption("opt1", "val1");

        assertThat(reader.getLines(), contains("opt1=val1"));
    }

    @Test
    public void whenFileContainsOptionBeingSet_thenSetOptionOverwritesIt() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.println("opt3=val3");
        writer.close();

        editor.setOption("opt2", "newval2");

        assertThat(reader.getLines(), contains(
                "opt1=val1",
                "opt2=newval2",
                "opt3=val3"));
    }

    @Test
    public void whenOptionBeingSetHasNoArg_thenSetOptionWritesItWithNoEqualsSign() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();

        editor.setOption("opt3");

        assertThat(reader.getLines(), contains(
                "opt1=val1",
                "opt2=val2",
                "opt3"));
    }

    @Test
    public void whenFileContainsOptionWithoutArg_thenSetOptionOverwritesIt() {
        writer.println("opt1");
        writer.println("opt2=val2");
        writer.close();

        editor.setOption("opt1", "val1");

        assertThat(reader.getLines(), contains(
                "opt1=val1",
                "opt2=val2"));
    }

    @Test
    public void whenFileContainsOptionWithoutArg_thenSettingItAgainChangesNothing() {
        writer.println("opt1");
        writer.close();

        editor.setOption("opt1");

        assertThat(reader.getLines(), contains("opt1"));
    }

    @Test
    public void whenFileHasBlankOrCommentLines_thenTheyArePreserved() {
        writer.println("# Comment 1");
        writer.println("opt1=val1");
        writer.println();
        writer.println("# Comment 2");
        writer.println("opt2=val2");
        writer.close();

        editor.setOption("opt3=val3");

        assertThat(reader.getLines(), contains(
                "# Comment 1",
                "opt1=val1",
                "",
                "# Comment 2",
                "opt2=val2",
                "opt3=val3"));
    }

    @Test
    public void whenFileContainsOptionBeingCleared_thenClearOptionRemovesIt() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();

        editor.clearOption("opt2");

        assertThat(reader.getLines(), contains("opt1=val1"));
    }

    @Test
    public void whenFileDoesNotContainOptionBeingCleared_thenClearOptionIsNoOp() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();

        editor.clearOption("opt3");

        assertThat(reader.getLines(), contains(
                "opt1=val1",
                "opt2=val2"));
    }

    @Test
    public void whenFileDoesNotExist_thenClearOptionIsNoOp() {
        writer.close();
        assertTrue(file.delete());
        editor.clearOption("opt1");
        assertFalse(file.exists());
    }

    // A comment, an option with a longer name and a line without a value do not count
    @Test
    public void getOptionArgsReturnsTheArgOfEachLineWhichSetsTheOption() {
        writer.println("opt1=val1");
        writer.println("#opt2=commented");
        writer.println("opt2=val2,val3");
        writer.println("opt22=other");
        writer.println("opt2=val4");
        writer.println("opt2");
        writer.close();

        assertThat(editor.getOptionArgs("opt2"), contains("val2,val3", "val4"));
        assertThat(editor.getOptionArgs("opt3"), empty());
    }

    @Test
    public void whenFileDoesNotExist_thenGetOptionArgsIsEmpty() {
        writer.close();
        assertTrue(file.delete());

        assertThat(editor.getOptionArgs("opt1"), empty());
        assertFalse(file.exists());
    }

    // For example on a full disk, where the file can be opened
    @Test
    public void whenAWriteFails_thenSetOptionAndClearOptionThrowAndPreserveOriginal() throws IOException {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();
        ConfigFileEditor failingEditor = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter(File target) {
                return new PrintWriter(new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        throw new IOException("No space left on device");
                    }
                });
            }
        };

        assertThrows(UncheckedIOException.class, () -> failingEditor.setOption("opt3", "val3"));
        assertThrows(UncheckedIOException.class, () -> failingEditor.clearOption("opt1"));
        assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
        assertEquals(List.of(file.toPath()), listFiles(tempDir));
    }

    // A file system can report a failed write only when the file is closed
    @Test
    public void whenTheCloseFails_thenSetOptionThrowsAndPreservesOriginal() throws IOException {
        writer.println("opt1=val1");
        writer.close();
        ConfigFileEditor failingEditor = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter(File target) {
                return new PrintWriter(new OutputStream() {
                    @Override
                    public void write(int b) {
                    }

                    @Override
                    public void close() throws IOException {
                        throw new IOException("Disk quota exceeded");
                    }
                });
            }
        };

        assertThrows(UncheckedIOException.class, () -> failingEditor.setOption("opt2", "val2"));
        assertThat(reader.getLines(), contains("opt1=val1"));
        assertEquals(List.of(file.toPath()), listFiles(tempDir));
    }

    // Leaving the file alone when nothing changes avoids unnecessary writes
    @Test
    public void whenNothingChanges_thenTheFileIsNotWritten() {
        writer.println("opt1=val1");
        writer.close();
        ConfigFileEditor editorWithoutWriter = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter(File target) {
                throw new AssertionError("The file must not be written");
            }
        };

        editorWithoutWriter.setOption("opt1", "val1");
        editorWithoutWriter.clearOption("opt2");

        assertThat(reader.getLines(), contains("opt1=val1"));
    }

    @Test
    public void whenFileIsASymbolicLink_thenTargetIsUpdatedAndLinkIsPreserved() throws IOException {
        Path targetDir = Files.createDirectory(tempDir.resolve("target"));
        Path realFile = targetDir.resolve("real-bisq.properties");
        Files.write(realFile, List.of("opt1=val1", "opt2=val2"));
        Path linkFile = tempDir.resolve("link-bisq.properties");
        Files.createSymbolicLink(linkFile, realFile);

        ConfigFileEditor linkEditor = new ConfigFileEditor(linkFile.toFile());
        linkEditor.setOption("opt3", "val3");
        linkEditor.clearOption("opt1");

        assertTrue(Files.isSymbolicLink(linkFile));
        assertEquals(realFile.toRealPath(), linkFile.toRealPath());
        assertThat(new ConfigFileReader(realFile.toFile()).getLines(), contains("opt2=val2", "opt3=val3"));

        ConfigFileEditor failingLinkEditor = new ConfigFileEditor(linkFile.toFile()) {
            @Override
            PrintWriter newWriter(File target) {
                return new PrintWriter(new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        throw new IOException("No space left on device");
                    }
                });
            }
        };
        assertThrows(UncheckedIOException.class, () -> failingLinkEditor.setOption("opt4", "val4"));
        assertTrue(Files.isSymbolicLink(linkFile));
        assertThat(new ConfigFileReader(realFile.toFile()).getLines(), contains("opt2=val2", "opt3=val3"));
        assertEquals(List.of(realFile), listFiles(targetDir));
    }

    private static List<Path> listFiles(Path dir) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.toList();
        }
    }
}
