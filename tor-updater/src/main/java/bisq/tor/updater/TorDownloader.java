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
public class TorDownloader implements AutoCloseable {
    public static final String VERSION = "15.0.23";
    private static final String TOR_DIST_DOMAIN_BASE_URL = "https://dist.torproject.org/torbrowser/";
    private static final String TOR_ARCHIVE_DOMAIN_BASE_URL = "https://archive.torproject.org/tor-package-archive/torbrowser/";

    private final Path destinationDir;
    private final HttpClient httpClient;

    public TorDownloader(Path destinationDir) {
        this.destinationDir = destinationDir;
        httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public void close() {
        httpClient.close();
    }

    public ExpertBundle download() throws IOException, InterruptedException {
        Path downloadedExpertBundle = downloadExpertBundle();
        String fileName = downloadedExpertBundle.getFileName().toString();
        Path downloadedSignature = downloadSignatureForFile(fileName);
        return new ExpertBundle(downloadedExpertBundle, downloadedSignature);
    }

    private Path downloadExpertBundle() throws IOException, InterruptedException {
        String linuxFileName = "tor-expert-bundle-linux-x86_64-" + VERSION + ".tar.gz";
        Path targetFile = destinationDir.resolve(linuxFileName);
        downloadFile(linuxFileName, targetFile);
        return targetFile;
    }

    private Path downloadSignatureForFile(String baseFileName) throws IOException, InterruptedException {
        String signatureFileName = baseFileName + ".asc";
        Path targetFile = destinationDir.resolve(signatureFileName);
        downloadFile(signatureFileName, targetFile);
        return targetFile;
    }

    public void downloadFile(String fileName, Path destination) throws IOException, InterruptedException {
        String url = TOR_DIST_DOMAIN_BASE_URL + VERSION + "/" + fileName;
        HttpResponse<Path> response = downloadFromUrl(url, destination);

        if (response.statusCode() == 404) {
            log.info("Download failed with 404. Only the latest version is hosted at dist.torproject.org. Trying archive.torproject.org...\"");
            url = TOR_ARCHIVE_DOMAIN_BASE_URL + VERSION + "/" + fileName;
            response = downloadFromUrl(url, destination);
        }

        if (response.statusCode() != 200) {
            log.error("Download failed with status code {}", response.statusCode());
            throw new IOException("HTTP response code: " + response.statusCode());
        }
    }

    private HttpResponse<Path> downloadFromUrl(String url, Path destination) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .timeout(Duration.ofSeconds(30))
                .build();

        log.info("Downloading {}", url);
        HttpResponse.BodyHandler<Path> bodyHandler = HttpResponse.BodyHandlers
                .ofFile(destination, StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        return httpClient.send(request, bodyHandler);
    }
}
