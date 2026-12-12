package bisq.tor.updater.verification;

public class CannotParseSignatureException extends Exception {
    public CannotParseSignatureException(String message) {
        super(message);
    }

    public CannotParseSignatureException(String message, Throwable cause) {
        super(message, cause);
    }
}
