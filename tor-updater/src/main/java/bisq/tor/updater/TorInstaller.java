package bisq.tor.updater;

import org.bouncycastle.openpgp.PGPPublicKeyRingCollection;

import java.nio.file.Files;
import java.nio.file.Path;

import java.io.IOException;

import java.util.List;
import java.util.concurrent.TimeUnit;

public class TorInstaller {
    private final Path workingDir;
    private final Path installDir;

    public TorInstaller(Path workingDir, Path installDir) {
        this.workingDir = workingDir;
        this.installDir = installDir;
    }

    public void install() throws Exception {
        try (var torDownloader = new TorDownloader(workingDir)) {
            ExpertBundle expertBundle = torDownloader.download();

            PGPPublicKeyRingCollection torPublicKeyFromResources = PGPPublicKeyRingLoader.loadPublicKeyRingFromResources();
            PGPPublicKeyRingCollection verifiedPublicKey = PGPPublicKeyRingLoader.verify(torPublicKeyFromResources);

            TorBundleVerifier bundleVerifier = new TorBundleVerifier(verifiedPublicKey);
            bundleVerifier.verify(expertBundle);

            extractUsingTarCommand(expertBundle.bundle());
        }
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
}
