package bisq.tor.updater.verification;

import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection;
import org.bouncycastle.openpgp.PGPUtil;
import org.bouncycastle.openpgp.operator.jcajce.JcaKeyFingerprintCalculator;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

import java.util.HexFormat;



import bisq.tor.updater.TorDownloader;

public class PGPPublicKeyRingLoader {
    static final String TOR_DEVELOPERS_KEY_FINGERPRINT = "EF6E286DDA85EA2A4BA7DE684E2C6E8793298290";

    public static PGPPublicKeyRingCollection verify(PGPPublicKeyRingCollection keyRingCollection) throws PublicKeyVerificationFailedException {
        return verify(keyRingCollection, TOR_DEVELOPERS_KEY_FINGERPRINT);
    }

    static PGPPublicKeyRingCollection verify(PGPPublicKeyRingCollection keyRingCollection,
                                             String expectedFingerprint) throws PublicKeyVerificationFailedException {
        byte[] expectedKeyFingerprint = HexFormat.of().parseHex(expectedFingerprint);
        PGPPublicKey publicKey = keyRingCollection.getPublicKey(expectedKeyFingerprint);

        if (publicKey == null) {
            throw new PublicKeyVerificationFailedException("Fingerprint of Tor Browser Developer's key " +
                    "doesn't match expected fingerprint (" + expectedFingerprint + ").");
        }

        if (!publicKey.isMasterKey()) {
            throw new PublicKeyVerificationFailedException("Key of given fingerprint (" + expectedFingerprint + ") " +
                    "is not a master key.");
        }

        return keyRingCollection;
    }

    public static PGPPublicKeyRingCollection loadPublicKeyRingFromResources() throws PublicKeyVerificationFailedException {
        try (InputStream resourceStream = getPublicKeyFromResourcesInputStream();
             InputStream bufferedStream = new BufferedInputStream(resourceStream);
             InputStream decoderStream = PGPUtil.getDecoderStream(bufferedStream)) {

            var keyRingCollection = new PGPPublicKeyRingCollection(decoderStream, new JcaKeyFingerprintCalculator());
            int size = keyRingCollection.size();
            if (size != 1) {
                throw new PublicKeyVerificationFailedException(size + " public key rings found.");
            }

            return keyRingCollection;
        } catch (IOException | PGPException e) {
            throw new PublicKeyVerificationFailedException("Couldn't load Tor Developer's public key.", e);
        }
    }

    private static InputStream getPublicKeyFromResourcesInputStream() {
        String fileName = "Tor_Browser_Developers_(signing_key).asc";
        ClassLoader classLoader = PGPPublicKeyRingLoader.class.getClassLoader();
        return classLoader.getResourceAsStream(fileName);
    }
}
