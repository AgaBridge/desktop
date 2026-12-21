package agabridge.protocol;

import agabridge.Language;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * ECDH (secp256r1) oturum anahtari anlasmasi + AES-256-GCM satir bazli sifreleme ve replay korumasi.
 * Her paket 4 byte oturum on eki + 8 byte artan sayactan olusan benzersiz 96-bit IV kullanir.
 */
public final class SessionCrypto {
    public static final String ENC_PREFIX = "ENC:";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_LEN = 12;
    private static final byte[] KDF_LABEL = "AgaBridge-AES256-GCM-v1".getBytes(StandardCharsets.UTF_8);

    private final SecretKeySpec aesKey;
    private final byte[] sendPrefix;
    private final byte[] channelBinding;
    private final Object sendLock = new Object();
    private final Object recvLock = new Object();
    private long sendSeq = 0L;
    private long lastRecvSeq = -1L;
    private final byte[] expectedRecvPrefix;

    private SessionCrypto(byte[] keyBytes, byte[] sendPrefix, byte[] expectedRecvPrefix, byte[] channelBinding) {
        this.aesKey = new SecretKeySpec(keyBytes, "AES");
        this.sendPrefix = sendPrefix;
        this.expectedRecvPrefix = expectedRecvPrefix;
        this.channelBinding = channelBinding;
    }

    public static KeyPair generateEphemeralKeyPair() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        return kpg.generateKeyPair();
    }

    public static byte[] randomNonce(int len) {
        byte[] out = new byte[len];
        new SecureRandom().nextBytes(out);
        return out;
    }

    public static String encodeHelloPayload(KeyPair kp, byte[] nonce) {
        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        String nonceB64 = Base64.getEncoder().encodeToString(nonce);
        return pubB64 + "|" + nonceB64;
    }

    public static SessionCrypto establish(
            KeyPair localKeyPair,
            byte[] localNonce,
            String peerHelloPayload,
            boolean isServer
    ) throws GeneralSecurityException {
        if (peerHelloPayload == null) {
            throw new GeneralSecurityException(Language.text("Bos KEY_EXCHANGE verisi.", "Empty KEY_EXCHANGE data."));
        }
        String[] parts = peerHelloPayload.split("\\|", 2);
        if (parts.length != 2) {
            throw new GeneralSecurityException(Language.text("Gecersiz KEY_EXCHANGE formati.", "Invalid KEY_EXCHANGE format."));
        }
        byte[] peerPubBytes;
        byte[] peerNonce;
        try {
            peerPubBytes = Base64.getDecoder().decode(parts[0].trim());
            peerNonce = Base64.getDecoder().decode(parts[1].trim());
        } catch (IllegalArgumentException ex) {
            throw new GeneralSecurityException(Language.text("Bozuk Base64 KEY_EXCHANGE verisi.", "Invalid Base64 in KEY_EXCHANGE."), ex);
        }
        if (peerNonce.length < 16) {
            throw new GeneralSecurityException(Language.text("Gecersiz nonce uzunlugu.", "Invalid nonce length."));
        }

        PublicKey peerPub = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(peerPubBytes));
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(localKeyPair.getPrivate());
        ka.doPhase(peerPub, true);
        byte[] sharedSecret = ka.generateSecret();

        byte[] localPubBytes = localKeyPair.getPublic().getEncoded();
        byte[] clientPub = isServer ? peerPubBytes : localPubBytes;
        byte[] serverPub = isServer ? localPubBytes : peerPubBytes;
        byte[] clientNonce = isServer ? peerNonce : localNonce;
        byte[] serverNonce = isServer ? localNonce : peerNonce;

        MessageDigest kdf = MessageDigest.getInstance("SHA-256");
        kdf.update(sharedSecret);
        kdf.update(clientNonce);
        kdf.update(serverNonce);
        kdf.update(KDF_LABEL);
        byte[] aesKeyBytes = kdf.digest();

        MessageDigest cb = MessageDigest.getInstance("SHA-256");
        cb.update(clientPub);
        cb.update(serverPub);
        cb.update(clientNonce);
        cb.update(serverNonce);
        byte[] binding = cb.digest();

        // Her yon icin nonce'lardan turetilen ve yon biti (bit 7) ayristirilmis 4-byte IV on eki
        byte[] clientPrefix = Arrays.copyOfRange(clientNonce, 0, 4);
        clientPrefix[0] = (byte) (clientPrefix[0] & 0x7F);
        byte[] serverPrefix = Arrays.copyOfRange(serverNonce, 0, 4);
        serverPrefix[0] = (byte) ((serverPrefix[0] & 0x7F) | 0x80);
        byte[] sendPrefix = isServer ? serverPrefix : clientPrefix;
        byte[] expectedRecvPrefix = isServer ? clientPrefix : serverPrefix;
        Arrays.fill(sharedSecret, (byte) 0);

        return new SessionCrypto(aesKeyBytes, sendPrefix, expectedRecvPrefix, binding);
    }

    public String computeAuthProof(String secretCredential, String domain) throws GeneralSecurityException {
        if (secretCredential == null || secretCredential.isEmpty()) {
            return "";
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secretCredential.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(domain.getBytes(StandardCharsets.UTF_8));
        mac.update(channelBinding);
        return Base64.getEncoder().encodeToString(mac.doFinal());
    }

    public boolean verifyAuthProof(String secretCredential, String domain, String receivedProof) {
        if (secretCredential == null || secretCredential.isEmpty() || receivedProof == null || receivedProof.isEmpty()) {
            return false;
        }
        try {
            String expected = computeAuthProof(secretCredential, domain);
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    receivedProof.getBytes(StandardCharsets.UTF_8)
            );
        } catch (GeneralSecurityException ex) {
            return false;
        }
    }

    public String encryptLine(String plainLine) throws GeneralSecurityException {
        synchronized (sendLock) {
            long seq = sendSeq++;
            byte[] iv = new byte[IV_LEN];
            System.arraycopy(sendPrefix, 0, iv, 0, 4);
            ByteBuffer.wrap(iv, 4, 8).putLong(seq);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plainLine.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[IV_LEN + ct.length];
            System.arraycopy(iv, 0, combined, 0, IV_LEN);
            System.arraycopy(ct, 0, combined, IV_LEN, ct.length);
            return ENC_PREFIX + Base64.getEncoder().encodeToString(combined);
        }
    }

    public String decryptLine(String wireLine) throws GeneralSecurityException {
        synchronized (recvLock) {
            if (wireLine == null || !wireLine.startsWith(ENC_PREFIX)) {
                throw new GeneralSecurityException(Language.text("Sifresiz mesaj reddedildi.", "Unencrypted message rejected."));
            }
            byte[] combined;
            try {
                combined = Base64.getDecoder().decode(wireLine.substring(ENC_PREFIX.length()).trim());
            } catch (IllegalArgumentException ex) {
                throw new GeneralSecurityException(Language.text("Bozuk Base64 sifreli paket.", "Invalid Base64 in encrypted packet."), ex);
            }
            if (combined.length < IV_LEN + 16) {
                throw new GeneralSecurityException(Language.text("Bozuk sifreli paket.", "Invalid encrypted packet."));
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_LEN);
            byte[] prefix = Arrays.copyOfRange(iv, 0, 4);
            long seq = ByteBuffer.wrap(iv, 4, 8).getLong();
            if (!Arrays.equals(expectedRecvPrefix, prefix)) {
                throw new GeneralSecurityException(Language.text("Gecersiz oturum IV on eki.", "Invalid session IV prefix."));
            }
            if (seq <= lastRecvSeq) {
                throw new GeneralSecurityException(Language.text("Tekrar oynatma (replay) paketi reddedildi.", "Replayed packet rejected."));
            }

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(combined, IV_LEN, combined.length - IV_LEN);
            lastRecvSeq = seq;
            return new String(plain, StandardCharsets.UTF_8);
        }
    }

    public byte[] deriveSubKey(String label) throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(aesKey.getEncoded());
        md.update(channelBinding);
        md.update((label == null ? "" : label).getBytes(StandardCharsets.UTF_8));
        return md.digest();
    }

    public static byte[] encryptBinary(
            byte[] key32,
            byte[] ivPrefix4,
            long seq,
            byte[] plain,
            int offset,
            int len
    ) throws GeneralSecurityException {
        byte[] iv = buildBinaryIv(ivPrefix4, seq);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key32, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(plain, offset, len);
    }

    public static byte[] decryptBinary(
            byte[] key32,
            byte[] ivPrefix4,
            long seq,
            byte[] cipherBytes,
            int offset,
            int len
    ) throws GeneralSecurityException {
        byte[] iv = buildBinaryIv(ivPrefix4, seq);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key32, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(cipherBytes, offset, len);
    }

    private static byte[] buildBinaryIv(byte[] ivPrefix4, long seq) throws GeneralSecurityException {
        if (ivPrefix4 == null || ivPrefix4.length < 4) {
            throw new GeneralSecurityException(Language.text("Gecersiz ikili IV on eki.", "Invalid binary IV prefix."));
        }
        byte[] iv = new byte[IV_LEN];
        System.arraycopy(ivPrefix4, 0, iv, 0, 4);
        ByteBuffer.wrap(iv, 4, 8).putLong(seq);
        return iv;
    }
}
