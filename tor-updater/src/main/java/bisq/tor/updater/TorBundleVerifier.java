package bisq.tor.updater;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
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

import java.util.Optional;

public class TorBundleVerifier {
    static {
        Security.addProvider(new BouncyCastleProvider());
    }

    private Optional<PGPPublicKey> publicKey = Optional.empty();

    public boolean verify(ExpertBundle expertBundle) throws SignatureVerificationFailedException {
        try {
            PGPPublicKey verifiedPublicKey = PGPPublicKeyLoader.loadAndVerify();
            publicKey = Optional.of(verifiedPublicKey);

            PGPSignature signature = loadSignature(expertBundle.signature().toFile());
            return verifySignature(expertBundle.bundle().toFile(), signature);

        } catch (PublicKeyVerificationFailedException | CannotParseSignatureException e) {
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
            signature.init(verifierBuilderProvider, publicKey.orElseThrow());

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
