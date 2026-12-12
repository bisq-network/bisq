package bisq.tor.updater.verification;

public class SignatureVerificationFailedException extends Exception {
    public SignatureVerificationFailedException(String message) {
        super(message);
    }

    public SignatureVerificationFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
