package com.ziad.apkmerge;

import java.io.ByteArrayInputStream;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The key used to sign patched APKs.
 *
 * Two sources, in order of reliability on a phone:
 *   1. a raw PKCS#8 private key plus a DER certificate: no container, no
 *      password, nothing a platform provider can interpret differently;
 *   2. a keystore file, whose format is detected from the bytes instead of
 *      assumed. Android's JKS reader rejects anything that is not JKS with
 *      "Wrong version of key store", and older Android releases cannot read a
 *      modern PKCS#12 (PBES2/AES-256, HmacPBESHA256), so the bundled keystore
 *      is written with 3DES + SHA-1, which every Android version reads.
 */
public final class SigningKey {

    public final PrivateKey key;
    public final List<X509Certificate> chain;
    /** what actually opened, for the UI */
    public final String source;
    /** every attempt that failed, for the secondary technical line */
    public final String technical;

    private SigningKey(PrivateKey key, List<X509Certificate> chain, String source, String technical) {
        this.key = key;
        this.chain = chain;
        this.source = source;
        this.technical = technical;
    }

    /* ------------------------------ raw key pair ------------------------------ */

    public static SigningKey fromPk8(byte[] pk8, byte[] certDer) throws Exception {
        PrivateKey key = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(pk8));
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
        List<X509Certificate> chain = new ArrayList<>();
        chain.add(cert);
        return new SigningKey(key, chain, "PKCS#8 + DER cert", "");
    }

    /* -------------------------------- keystore -------------------------------- */

    static String detectFormat(byte[] d) {
        if (d == null || d.length < 4) return "unknown";
        if ((d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xED
                && (d[2] & 0xFF) == 0xFE && (d[3] & 0xFF) == 0xED) return "JKS";
        if (d[0] == 0x30) return "PKCS12";             // DER SEQUENCE
        if (d[0] == 'B' && d[1] == 'K' && d[2] == 'S') return "BKS";
        return "unknown";
    }

    public static SigningKey fromKeystore(byte[] data, char[] pass, String label) throws Exception {
        String detected = detectFormat(data);
        Set<String> order = new LinkedHashSet<>();
        if (!"unknown".equals(detected)) order.add(detected);
        order.add("PKCS12");
        order.add("JKS");
        order.add("BKS");
        StringBuilder log = new StringBuilder();
        log.append("detected=").append(detected);
        for (String type : order) {
            try {
                KeyStore ks = KeyStore.getInstance(type);
                ks.load(new ByteArrayInputStream(data), pass);
                String alias = firstKeyAlias(ks);
                if (alias == null) {
                    log.append("; ").append(type).append(": no key entry");
                    continue;
                }
                PrivateKey key = (PrivateKey) ks.getKey(alias, pass);
                java.security.cert.Certificate[] certs = ks.getCertificateChain(alias);
                if (key == null || certs == null || certs.length == 0) {
                    log.append("; ").append(type).append(": key or chain missing");
                    continue;
                }
                List<X509Certificate> chain = new ArrayList<>();
                for (java.security.cert.Certificate c : certs) chain.add((X509Certificate) c);
                log.append("; ").append(type).append(": OK");
                return new SigningKey(key, chain, label + " (" + type + ")", log.toString());
            } catch (Throwable t) {
                log.append("; ").append(type).append(": ")
                        .append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
            }
        }
        throw new IllegalStateException("cannot open " + label + " [" + log + "]");
    }

    private static String firstKeyAlias(KeyStore ks) throws Exception {
        Enumeration<String> aliases = ks.aliases();
        while (aliases.hasMoreElements()) {
            String a = aliases.nextElement();
            if (ks.isKeyEntry(a)) return a;
        }
        return null;
    }
}
