package bisq.tor.updater;

import java.time.Duration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import java.io.IOException;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class TorDownloader {
    private static final String VERSION = "15.0.23";
    private static final String URL_PREFIX = "https://dist.torproject.org/torbrowser/" + VERSION + "/";

    private final Path destinationDir;

    public TorDownloader(Path destinationDir) {
        this.destinationDir = destinationDir;
    }

    public ExpertBundle download() throws IOException, InterruptedException {
        Path downloadedExpertBundle = downloadExpertBundle();
        String fileName = downloadedExpertBundle.getFileName().toString();
        Path downloadedSignature = downloadSignatureForFile(fileName);
        return new ExpertBundle(downloadedExpertBundle, downloadedSignature);
    }

    private Path downloadExpertBundle() throws IOException, InterruptedException {
        String linuxUrl = "tor-expert-bundle-linux-x86_64-" + VERSION + ".tar.gz";
        Path targetFile = destinationDir.resolve(linuxUrl);
        String url = URL_PREFIX + linuxUrl;

        downloadFile(URI.create(url), targetFile);
        return targetFile;
    }

    private Path downloadSignatureForFile(String baseFileName) throws IOException, InterruptedException {
        String signatureFileName = baseFileName + ".asc";
        String signatureUrl = URL_PREFIX + signatureFileName;
        Path targetFile = destinationDir.resolve(signatureFileName);

        downloadFile(URI.create(signatureUrl), targetFile);
        return targetFile;
    }

    public static void downloadFile(URI url, Path destination) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()) {

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(url)
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();

            log.info("Downloading {}", url);
            HttpResponse.BodyHandler<Path> bodyHandler = HttpResponse.BodyHandlers
                    .ofFile(destination, StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);

            HttpResponse<Path> response = client.send(request, bodyHandler);
            if (response.statusCode() != 200) {
                log.error("Download failed with status code {}", response.statusCode());
                throw new IOException("HTTP response code: " + response.statusCode());
            }
        }
    }
}
