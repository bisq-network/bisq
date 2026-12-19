package bisq.common.config;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ConfigFileEditorTests {

    private File file;
    private PrintWriter writer;
    private ConfigFileReader reader;
    private ConfigFileEditor editor;

    @BeforeEach
    public void setUp() throws IOException {
        file = File.createTempFile("bisq", "properties");
        reader = new ConfigFileReader(file);
        editor = new ConfigFileEditor(file);
        writer = new PrintWriter(file);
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
        writer.flush();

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
        writer.flush();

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
        writer.flush();

        editor.setOption("opt1", "val1");

        assertThat(reader.getLines(), contains(
                "opt1=val1",
                "opt2=val2"));
    }

    @Test
    public void whenFileContainsOptionWithoutArg_thenSettingItAgainChangesNothing() {
        writer.println("opt1");
        writer.flush();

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
        writer.flush();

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
        writer.flush();

        editor.clearOption("opt2");

        assertThat(reader.getLines(), contains("opt1=val1"));
    }

    @Test
    public void whenFileDoesNotContainOptionBeingCleared_thenClearOptionIsNoOp() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.flush();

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
        writer.flush();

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
    public void whenAWriteFails_thenSetOptionAndClearOptionThrow() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.flush();
        ConfigFileEditor failingEditor = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter() {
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
    }

    // A file system can report a failed write only when the file is closed
    @Test
    public void whenTheCloseFails_thenSetOptionThrows() {
        ConfigFileEditor failingEditor = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter() {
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

        assertThrows(UncheckedIOException.class, () -> failingEditor.setOption("opt1", "val1"));
    }

    // The file is emptied before it is written again, so a failure in between would lose its content
    @Test
    public void whenNothingChanges_thenTheFileIsNotWritten() {
        writer.println("opt1=val1");
        writer.flush();
        ConfigFileEditor editorWithoutWriter = new ConfigFileEditor(file) {
            @Override
            PrintWriter newWriter() {
                throw new AssertionError("The file must not be written");
            }
        };

        editorWithoutWriter.setOption("opt1", "val1");
        editorWithoutWriter.clearOption("opt2");

        assertThat(reader.getLines(), contains("opt1=val1"));
    }
}
