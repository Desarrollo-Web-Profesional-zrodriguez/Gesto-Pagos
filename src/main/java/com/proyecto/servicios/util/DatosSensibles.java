package com.proyecto.servicios.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Utilidades para no exponer datos sensibles en logs/mensajes y para huellas de operaciones. */
public final class DatosSensibles {

    private static final Pattern IPV4_PATTERN = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    private DatosSensibles() {
    }

    /** 8324433882000000 -> ************0000 */
    public static String enmascararCuenta(String cuenta) {
        if (cuenta == null || cuenta.length() <= 4) {
            return "****";
        }
        return "*".repeat(cuenta.length() - 4) + cuenta.substring(cuenta.length() - 4);
    }

    /** Oculta direcciones IP u otros datos sensibles que el proveedor pueda incluir en textos de error. */
    public static String sanitizarTextoProveedor(String texto) {
        if (texto == null || texto.isBlank()) {
            return texto;
        }
        return IPV4_PATTERN.matcher(texto.trim()).replaceAll("[IP_OCULTA]");
    }

    /**
     * Convierte respuestas crudas o volcados técnicos de GestoPago (p. ej. mapas de IPs validIPS,
     * codigoDispositivo, idDistribuidor) en un resumen ejecutivo de una sola línea apto para tickets y correos.
     */
    public static String sintetizarRespuestaProveedor(String codigoRaw, String textoRaw) {
        String cod = (codigoRaw != null && !codigoRaw.isBlank()) ? codigoRaw.trim() : "-1";
        String limpio = sanitizarTextoProveedor(textoRaw);
        String lower = limpio != null ? limpio.toLowerCase() : "";

        if (lower.contains("validips")
                || lower.contains("validationcompleted")
                || lower.contains("codigodispositivo")
                || lower.contains("ip origen")
                || (lower.contains("isvalid=false") && !"02".equals(cod))) {
            String etiquetaCod = "-1".equals(cod) ? "-1" : cod + " / -1";
            return "Código " + etiquetaCod
                    + " (GestoPago): Origen de conexión pendiente de registro ante el proveedor.";
        }

        return switch (cod) {
            case "-1" -> "Código -1 (GestoPago): Operación rechazada por la pasarela del proveedor.";
            case "02" -> "Código 02 (GestoPago): Referencia o teléfono inválido para el servicio.";
            case "03" -> "Código 03 (GestoPago): Servicio temporalmente no disponible en el proveedor.";
            case "04" -> "Código 04 (GestoPago): Importe fuera del rango permitido.";
            case "05" -> "Código 05 (GestoPago): Sin disponibilidad operativa en el proveedor.";
            case "06" -> "Código 06 (GestoPago): Esta referencia ya fue pagada anteriormente.";
            case "09" -> "Código 09 (GestoPago): Convenio no habilitado en el proveedor.";
            case "55" -> lower.contains("referencia")
                    ? "Código 55 (GestoPago): La referencia ingresada no es válida para este servicio."
                    : "Código 55 / -1 (GestoPago): Origen de conexión pendiente de registro ante el proveedor.";
            default -> {
                if (limpio == null || limpio.isBlank()
                        || limpio.contains("{")
                        || limpio.contains("[IP_OCULTA]")
                        || lower.contains("iddistribuidor")
                        || limpio.length() > 140) {
                    yield "Código " + cod + " (GestoPago): Operación rechazada por el proveedor.";
                }
                yield "Código " + cod + " (GestoPago): " + limpio;
            }
        };
    }

    /** Hash SHA-256 hexadecimal; sirve como huella estable de una operación sin almacenar sus datos en claro. */
    public static String sha256(String valor) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(valor.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
