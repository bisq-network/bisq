package bisq.tor.updater.verification;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.PGPSignatureList;
import org.bouncycastle.openpgp.PGPUtil;
import org.bouncycastle.openpgp.jcajce.JcaPGPObjectFactory;
import org.bouncycastle.openpgp.operator.jcajce.JcaPGPContentVerifierBuilderProvider;

import java.security.Security;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;



import bisq.tor.updater.ExpertBundle;

public class TorBundleVerifier {
    static {
        Security.addProvider(new BouncyCastleProvider());
    }

    private final PGPPublicKeyRingCollection verifiedPublicKeyRing;

    public TorBundleVerifier(PGPPublicKeyRingCollection verifiedPublicKeyRing) {
        this.verifiedPublicKeyRing = verifiedPublicKeyRing;
    }

    public void verify(ExpertBundle expertBundle) throws SignatureVerificationFailedException {
        try {
            PGPSignature signature = loadSignature(expertBundle.signature().toFile());
            boolean isSuccess = verifySignature(expertBundle.bundle().toFile(), signature);
            if (!isSuccess) {
                throw new SignatureVerificationFailedException("File is corrupt. Computed signature doesn't match expected signature.");
            }

        } catch (CannotParseSignatureException e) {
            throw new SignatureVerificationFailedException("Signature verification failed.", e);
        }
    }

    private PGPSignature loadSignature(File signatureFile) throws CannotParseSignatureException {
        try (var fileInputStream = new FileInputStream(signatureFile);
             var bufferedStream = new BufferedInputStream(fileInputStream);
             var decoderStream = PGPUtil.getDecoderStream(bufferedStream)) {

            JcaPGPObjectFactory pgpObjectFactory = new JcaPGPObjectFactory(decoderStream);
            Object object = pgpObjectFactory.nextObject();

            if (!(object instanceof PGPSignatureList sigList)) {
                throw new CannotParseSignatureException("Signature file doesn't contain a valid PGP signature (" +
                        signatureFile.getName() + " is not a PGPSignatureList).");
            }

            if (sigList.size() != 1) {
                throw new CannotParseSignatureException("Signature file doesn't contain exactly one valid PGP signature.");
            }

            return sigList.get(0);

        } catch (IOException e) {
            throw new CannotParseSignatureException("Can't read provided signature.", e);
        }
    }

    private boolean verifySignature(File downloadedFile,
                                    PGPSignature signature) throws SignatureVerificationFailedException {
        try (var fileInputStream = new FileInputStream(downloadedFile);
             var inputStream = new BufferedInputStream(fileInputStream)) {

            var verifierBuilderProvider = new JcaPGPContentVerifierBuilderProvider()
                    .setProvider(BouncyCastleProvider.PROVIDER_NAME);

            long signatureKeyID = signature.getKeyID();
            PGPPublicKey publicKey = verifiedPublicKeyRing.getPublicKey(signatureKeyID);
            if (publicKey == null) {
                throw new SignatureVerificationFailedException("Expert Bundle signed with unknown key " +
                        "(keyId=" + signatureKeyID + ").");
            }

            signature.init(verifierBuilderProvider, publicKey);

            byte[] buffer = new byte[8192];
            int len;
            while ((len = inputStream.read(buffer)) >= 0) {
                signature.update(buffer, 0, len);
            }

            return signature.verify();
        } catch (IOException e) {
            throw new SignatureVerificationFailedException("Can't open file to verify.", e);
        } catch (PGPException e) {
            throw new SignatureVerificationFailedException("Signature is wrong.", e);
        }
    }
}
