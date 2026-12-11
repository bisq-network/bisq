package bisq.tor.updater;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.file.Path;

import java.io.IOException;

import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class TorDownloader {
    private static final String VERSION = "15.0.23";
    private static final String TOR_DIST_DOMAIN_BASE_URL = "https://dist.torproject.org/torbrowser/";
    private static final String TOR_ARCHIVE_DOMAIN_BASE_URL = "https://archive.torproject.org/tor-package-archive/torbrowser/";

    private final Path destinationDir;
    private Optional<HttpClient> httpClient = Optional.empty();

    public TorDownloader(Path destinationDir) {
        this.destinationDir = destinationDir;
    }

    public ExpertBundle download() throws IOException, InterruptedException {
        Path downloadedExpertBundle = downloadExpertBundle();
        String fileName = downloadedExpertBundle.getFileName().toString();
        Path downloadedSignature = downloadSignatureForFile(fileName);

        httpClient.ifPresent(HttpClient::close);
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
        HttpClient client;
        if (httpClient.isEmpty()) {
            client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();

            httpClient = Optional.of(client);
        } else {
            client = httpClient.get();
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();

        log.info("Downloading {}", url);
        return client.send(request, HttpResponse.BodyHandlers.ofFile(destination));
    }
}
