package bisq.tor.updater;

public class SignatureVerificationFailedException extends Exception {
    public SignatureVerificationFailedException(String message) {
        super(message);
    }

    public SignatureVerificationFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
