package bisq.tor.updater.verification;

public class PublicKeyVerificationFailedException extends Exception {
    public PublicKeyVerificationFailedException(String message) {
        super(message);
    }

    public PublicKeyVerificationFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
