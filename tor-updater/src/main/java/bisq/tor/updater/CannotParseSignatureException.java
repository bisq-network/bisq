package bisq.tor.updater;

public class CannotParseSignatureException extends Exception {
    public CannotParseSignatureException(String message) {
        super(message);
    }

    public CannotParseSignatureException(String message, Throwable cause) {
        super(message, cause);
    }
}
