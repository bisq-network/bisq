package bisq.tor.updater;

import org.bouncycastle.openpgp.PGPPublicKeyRingCollection;

import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

import java.io.IOException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;



import bisq.tor.updater.verification.PGPPublicKeyRingLoader;
import bisq.tor.updater.verification.TorBundleVerifier;

public class TorInstaller {
    private final Path workingDir;
    private final Path installDir;

    public TorInstaller(Path workingDir, Path installDir) {
        this.workingDir = workingDir;
        this.installDir = installDir;
    }

    public void install() throws Exception {
        Optional<Version> installedTorVersion = checkInstalledTorVersion();
        if (installedTorVersion.isPresent()) {
            if (!needToUpdateTor(installedTorVersion.get())) {
                return;
            }

            emptyInstallDirectory();
        }

        try (var torDownloader = new TorDownloader(workingDir)) {
            ExpertBundle expertBundle = torDownloader.download();

            PGPPublicKeyRingCollection torPublicKeyFromResources = PGPPublicKeyRingLoader.loadPublicKeyRingFromResources();
            PGPPublicKeyRingCollection verifiedPublicKey = PGPPublicKeyRingLoader.verify(torPublicKeyFromResources);

            TorBundleVerifier bundleVerifier = new TorBundleVerifier(verifiedPublicKey);
            bundleVerifier.verify(expertBundle);

            extractUsingTarCommand(expertBundle.bundle());
            markInstallationAsSuccess();
        }
    }

    private boolean needToUpdateTor(Version installedVersion) {
        Version versionToInstall = new Version(TorDownloader.VERSION);
        return installedVersion.compareTo(versionToInstall) < 0;
    }

    private Optional<Version> checkInstalledTorVersion() throws IOException {
        Path successMarker = installDir.resolve(".success");
        if (!successMarker.toFile().exists()) {
            emptyInstallDirectory();
            return Optional.empty();
        }

        String[] expertBundleFiles = Objects.requireNonNull(installDir.toFile()
                .list((dir, name) -> name.startsWith("tor-expert-bundle-")));

        if (expertBundleFiles.length != 2) {
            return Optional.empty();
        }

        String fileName = expertBundleFiles[0];
        String version = getVersionFromFileName(fileName);
        return Optional.of(new Version(version));
    }

    private void emptyInstallDirectory() throws IOException {
        Files.walkFileTree(installDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (!dir.equals(installDir)) {
                    Files.delete(dir);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void extractUsingTarCommand(Path tarArchive) throws IOException, InterruptedException {
        Files.createDirectories(installDir);

        List<String> command = List.of("tar",
                "--extract",
                "--file", tarArchive.toAbsolutePath().toString(),
                "--directory", installDir.toAbsolutePath().toString());

        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();

        try {
            boolean exited = process.waitFor(5, TimeUnit.MINUTES);
            if (!exited) {
                throw new CannotExtractTorBundleException("Tar extraction process still running after 5 minutes " +
                        "and was killed.");
            }

            int exitCode = process.exitValue();
            if (exitCode != 0) {
                throw new CannotExtractTorBundleException("Tar command failed with exit code: " + exitCode);
            }

        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private void markInstallationAsSuccess() throws IOException {
        Files.writeString(installDir.resolve(".success"), "success");
    }

    private String getVersionFromFileName(String fileName) {
        // tor-expert-bundle-linux-x86_64-15.0.23.tar.gz
        String regex = "tor-expert-bundle-[a-z]+-[a-z0-9_]+-([0-9]+(?:\\.[0-9]+)+)";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(fileName);

        if (!matcher.find()) {
            throw new IllegalArgumentException("Can't read version number from: " + fileName);
        }
        return matcher.group(1);
    }
}
