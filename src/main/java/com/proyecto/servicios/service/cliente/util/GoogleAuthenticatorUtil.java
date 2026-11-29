package com.proyecto.servicios.service.cliente.util;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

/**
 * Implementación estándar RFC 6238 (TOTP) / RFC 4648 (Base32) compatible con Google Authenticator,
 * Microsoft Authenticator, Authy y llaveros TOTP nativos.
 */
public final class GoogleAuthenticatorUtil {

    public static final String DEFAULT_ISSUER = "GestoPagos";
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String HMAC_ALGORITHM = "HmacSHA1";
    private static final int SECRET_BYTES = 20; // 160 bits recomendados por RFC 4226 / Google Authenticator
    private static final int TIME_STEP_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int WINDOW_TOLERANCE = 1; // ±30 segundos de tolerancia de reloj
    private static final int QR_SIZE_PX = 280;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private GoogleAuthenticatorUtil() {
    }

    /** Genera una clave secreta Base32 aleatoria de 160 bits sin caracteres de relleno ('='). */
    public static String generarSecretoBase32() {
        byte[] buffer = new byte[SECRET_BYTES];
        SECURE_RANDOM.nextBytes(buffer);
        return encodeBase32(buffer);
    }

    /** Formatea una clave Base32 en bloques de 4 caracteres para captura manual cómoda. */
    public static String formatearSecretoManual(String secretBase32) {
        if (secretBase32 == null || secretBase32.isBlank()) {
            return "";
        }
        String clean = secretBase32.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < clean.length(); i++) {
            if (i > 0 && i % 4 == 0) {
                sb.append(' ');
            }
            sb.append(clean.charAt(i));
        }
        return sb.toString();
    }

    /** Construye la URI estándar otpauth://totp/... para escanear desde Google Authenticator. */
    public static String construirOtpAuthUri(String issuer, String accountName, String secretBase32) {
        String safeIssuer = (issuer != null && !issuer.isBlank()) ? issuer.trim() : DEFAULT_ISSUER;
        String safeAccount = (accountName != null && !accountName.isBlank()) ? accountName.trim() : "usuario";
        String cleanSecret = normalizarSecreto(secretBase32);

        String label = urlEncode(safeIssuer) + ":" + urlEncode(safeAccount);
        return "otpauth://totp/" + label
                + "?secret=" + urlEncode(cleanSecret)
                + "&issuer=" + urlEncode(safeIssuer)
                + "&algorithm=SHA1&digits=" + CODE_DIGITS
                + "&period=" + TIME_STEP_SECONDS;
    }

    /** Genera una imagen PNG en formato Data URI (data:image/png;base64,...) lista para mostrar en Web y Móvil. */
    public static String generarQrDataUri(String otpAuthUri) {
        if (otpAuthUri == null || otpAuthUri.isBlank()) {
            throw new IllegalArgumentException("La URI otpauth no puede estar vacia");
        }
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 1);

            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(otpAuthUri, BarcodeFormat.QR_CODE, QR_SIZE_PX, QR_SIZE_PX, hints);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(matrix, "PNG", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("No fue posible generar el codigo QR para Google Authenticator", e);
        }
    }

    /** Verifica un código de 6 dígitos contra el secreto Base32 en el instante actual (±1 ventana de 30s). */
    public static boolean verificarCodigo(String secretBase32, String codigoIngresado) {
        return verificarCodigoEnInstante(secretBase32, codigoIngresado, Instant.now());
    }

    /** Verifica un código de 6 dígitos en un instante determinado (facilita pruebas deterministas). */
    public static boolean verificarCodigoEnInstante(String secretBase32, String codigoIngresado, Instant instante) {
        if (secretBase32 == null || secretBase32.isBlank() || codigoIngresado == null) {
            return false;
        }
        String codigoLimpio = codigoIngresado.replaceAll("\\s+", "");
        if (!codigoLimpio.matches("^\\d{" + CODE_DIGITS + "}$")) {
            return false;
        }
        byte[] keyBytes;
        try {
            keyBytes = decodeBase32(secretBase32);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (keyBytes.length == 0) {
            return false;
        }

        long currentWindow = instante.getEpochSecond() / TIME_STEP_SECONDS;
        for (int offset = -WINDOW_TOLERANCE; offset <= WINDOW_TOLERANCE; offset++) {
            String esperado = generarCodigoParaContador(keyBytes, currentWindow + offset);
            if (comparacionTiempoConstante(esperado, codigoLimpio)) {
                return true;
            }
        }
        return false;
    }

    /** Genera el código TOTP actual de 6 dígitos para una clave Base32 (útil en pruebas unitarias/integración). */
    public static String generarCodigoActual(String secretBase32) {
        return generarCodigoEnInstante(secretBase32, Instant.now());
    }

    public static String generarCodigoEnInstante(String secretBase32, Instant instante) {
        byte[] keyBytes = decodeBase32(secretBase32);
        long counter = instante.getEpochSecond() / TIME_STEP_SECONDS;
        return generarCodigoParaContador(keyBytes, counter);
    }

    private static String generarCodigoParaContador(byte[] keyBytes, long counter) {
        try {
            byte[] counterBytes = ByteBuffer.allocate(8).putLong(counter).array();
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALGORITHM));
            byte[] hash = mac.doFinal(counterBytes);

            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);

            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Algoritmo HmacSHA1 no disponible", e);
        }
    }

    private static boolean comparacionTiempoConstante(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static String normalizarSecreto(String secretBase32) {
        if (secretBase32 == null) {
            return "";
        }
        return secretBase32.replaceAll("[\\s=-]+", "").toUpperCase(Locale.ROOT);
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String encodeBase32(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder output = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = data[0] & 0xFF;
        int next = 1;
        int bitsLeft = 8;
        while (bitsLeft > 0 || next < data.length) {
            if (bitsLeft < 5) {
                if (next < data.length) {
                    buffer <<= 8;
                    buffer |= (data[next++] & 0xFF);
                    bitsLeft += 8;
                } else {
                    int pad = 5 - bitsLeft;
                    buffer <<= pad;
                    bitsLeft += pad;
                }
            }
            int index = (buffer >> (bitsLeft - 5)) & 0x1F;
            bitsLeft -= 5;
            output.append(BASE32_ALPHABET.charAt(index));
        }
        return output.toString();
    }

    static byte[] decodeBase32(String encoded) {
        String clean = normalizarSecreto(encoded);
        if (clean.isEmpty()) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(clean.length() * 5 / 8);
        int buffer = 0;
        int bitsLeft = 0;
        for (int i = 0; i < clean.length(); i++) {
            char ch = clean.charAt(i);
            int val = BASE32_ALPHABET.indexOf(ch);
            if (val < 0) {
                throw new IllegalArgumentException("Caracter Base32 invalido: " + ch);
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out.write((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out.toByteArray();
    }
}
