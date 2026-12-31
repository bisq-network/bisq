package bisq.common.config;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.List;
import java.util.Set;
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
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    // A mounted file or, on Windows, one which another program has open
    @Test
    public void whenTheFileCannotBeReplaced_thenItIsOverwritten() throws IOException {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();
        ConfigFileEditor editorOfMountedFile = new ConfigFileEditor(file) {
            @Override
            void move(Path source, Path target) throws IOException {
                throw new FileSystemException(source.toString(), target.toString(), "Device or resource busy");
            }
        };

        editorOfMountedFile.setOption("opt3", "val3");
        editorOfMountedFile.clearOption("opt1");

        assertThat(reader.getLines(), contains("opt2=val2", "opt3=val3"));
        assertEquals(List.of(file.toPath()), listFiles(tempDir));
    }

    // Some mounts refuse a change of the permissions, and a new file belongs to the user and their main group
    @Test
    public void whenTheFileCannotKeepItsPermissions_thenItIsOverwritten() throws IOException {
        writer.println("opt1=val1");
        writer.close();
        ConfigFileEditor editorOfSharedFile = new ConfigFileEditor(file) {
            @Override
            void copyPermissions(Path source, Path target) throws IOException {
                throw new FileSystemException(target.toString(), null, "Operation not permitted");
            }

            @Override
            void move(Path source, Path target) {
                throw new AssertionError("The file must not be replaced");
            }
        };

        editorOfSharedFile.setOption("opt2", "val2");

        assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
        assertEquals(List.of(file.toPath()), listFiles(tempDir));
    }

    @Test
    public void whenTheOverwriteFails_thenTheOptionsAreKept() {
        writer.println("opt1=val1");
        writer.println("opt2=val2");
        writer.close();
        ConfigFileEditor failingEditor = new ConfigFileEditor(file) {
            private boolean hasFailed;

            @Override
            void move(Path source, Path target) throws IOException {
                throw new FileSystemException(source.toString(), target.toString(), "Device or resource busy");
            }

            @Override
            PrintWriter newWriter(File target) throws FileNotFoundException {
                PrintWriter targetWriter = super.newWriter(target);
                if (hasFailed || !target.getName().equals(file.getName())) {
                    return targetWriter;
                }
                hasFailed = true;
                targetWriter.close();
                return new PrintWriter(new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        throw new IOException("No space left on device");
                    }
                });
            }
        };

        assertThrows(UncheckedIOException.class, () -> failingEditor.setOption("opt3", "val3"));

        assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
    }

    @Test
    public void whenTheDirectoryIsReadOnly_thenTheFileIsOverwritten() throws IOException {
        assumePosix();
        writer.println("opt1=val1");
        writer.close();
        Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("r-x------"));
        try {
            assumeFalse(Files.isWritable(tempDir), "The user can write everywhere");

            editor.setOption("opt2", "val2");

            assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
        } finally {
            Files.setPosixFilePermissions(tempDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    public void whenTheFileIsReadOnly_thenSetOptionThrowsAndPreservesOriginal() {
        writer.println("opt1=val1");
        writer.close();
        assertTrue(file.setReadOnly());
        try {
            assumeFalse(Files.isWritable(file.toPath()), "The user can write everywhere");

            assertThrows(UncheckedIOException.class, () -> editor.setOption("opt2", "val2"));
            assertThat(reader.getLines(), contains("opt1=val1"));
        } finally {
            assertTrue(file.setWritable(true));
        }
    }

    // The file can belong to another user or to a group which is not the main group of the user. A new file would not.
    @Test
    public void whenANewFileWouldBelongToAnotherUser_thenTheFileIsOverwritten() throws IOException {
        assertOverwrittenIfANewFileHas(true, false);
    }

    @Test
    public void whenANewFileWouldBelongToAnotherGroup_thenTheFileIsOverwritten() throws IOException {
        assertOverwrittenIfANewFileHas(false, true);
    }

    private void assertOverwrittenIfANewFileHas(boolean otherOwner, boolean otherGroup) throws IOException {
        assumePosix();
        writer.println("opt1=val1");
        writer.close();
        ConfigFileEditor editorOfSharedFile = new ConfigFileEditor(file) {
            @Override
            PosixFileAttributes readAttributes(Path path) throws IOException {
                PosixFileAttributes attributes = super.readAttributes(path);
                if (path.getFileName().equals(file.toPath().getFileName())) {
                    return attributes;
                }
                UserPrincipal owner = otherOwner ? mock(UserPrincipal.class) : attributes.owner();
                GroupPrincipal group = otherGroup ? mock(GroupPrincipal.class) : attributes.group();
                PosixFileAttributes ofNewFile = mock(PosixFileAttributes.class);
                when(ofNewFile.owner()).thenReturn(owner);
                when(ofNewFile.group()).thenReturn(group);
                return ofNewFile;
            }

            @Override
            void move(Path source, Path target) {
                throw new AssertionError("The file must not be replaced");
            }
        };

        editorOfSharedFile.setOption("opt2", "val2");

        assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
        assertEquals(List.of(file.toPath()), listFiles(tempDir));
    }

    @Test
    public void whenTheFileIsWritten_thenItKeepsItsPermissions() throws IOException {
        assumePosix();
        writer.println("opt1=val1");
        writer.close();
        Set<PosixFilePermission> readableForGroup = PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(file.toPath(), readableForGroup);

        editor.setOption("opt2", "val2");

        assertThat(reader.getLines(), contains("opt1=val1", "opt2=val2"));
        assertEquals(readableForGroup, Files.getPosixFilePermissions(file.toPath()));
    }

    private static void assumePosix() {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
    }

    private static List<Path> listFiles(Path dir) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.toList();
        }
    }
}
