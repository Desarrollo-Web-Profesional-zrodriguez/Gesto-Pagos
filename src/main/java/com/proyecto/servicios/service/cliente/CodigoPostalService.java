package com.proyecto.servicios.service.cliente;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.proyecto.servicios.exception.RecursoNoEncontradoException;
import com.proyecto.servicios.exception.ReglaNegocioException;
import com.proyecto.servicios.model.cliente.CodigoPostalResponse;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class CodigoPostalService {

    private static final String SEPOMEX_PRIMARY_URL = "https://apicp.softfortoday.com/api/v1/codigos_postales/";
    private static final String ZIPPOPOTAM_FALLBACK_URL = "https://api.zippopotam.us/mx/";
    private static final String NOMINATIM_FALLBACK_URL =
            "https://nominatim.openstreetmap.org/search?country=mexico&format=json&addressdetails=1&postalcode=";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Map<String, CodigoPostalResponse> cache = new ConcurrentHashMap<>();

    public CodigoPostalService() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.objectMapper = new ObjectMapper();
    }

    public CodigoPostalService(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    public CodigoPostalResponse consultarPorCodigoPostal(String cpRaw) {
        String cp = cpRaw != null ? cpRaw.trim() : "";
        if (!cp.matches("^\\d{5}$")) {
            throw new ReglaNegocioException("El codigo postal debe contener exactamente 5 digitos numericos");
        }

        CodigoPostalResponse cached = cache.get(cp);
        if (cached != null) {
            return cached;
        }

        CodigoPostalResponse resolved = consultarProveedorPrimario(cp);
        if (resolved == null) {
            resolved = consultarProveedorRespaldo(cp);
        }

        if (resolved == null || resolved.getColonias() == null || resolved.getColonias().isEmpty()) {
            throw new RecursoNoEncontradoException(
                    "No se encontraron colonias registradas para el codigo postal " + cp);
        }

        if (cache.size() > 4000) {
            cache.clear();
        }
        cache.put(cp, resolved);
        return resolved;
    }

    private CodigoPostalResponse consultarProveedorPrimario(String cp) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(SEPOMEX_PRIMARY_URL + cp))
                    .timeout(Duration.ofSeconds(6))
                    .header("Accept", "application/json")
                    .header("User-Agent", "GestoPagos/1.0")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }

            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode arr = root.path("respuesta").path("codigos_postales");
            if (!arr.isArray() || arr.isEmpty()) {
                return null;
            }

            Set<String> colonias = new LinkedHashSet<>();
            String estado = "";
            String municipio = "";

            for (JsonNode item : arr) {
                String asentamiento = limpiarColonia(item.path("asentamiento").asText(""));
                if (asentamiento.length() >= 3) {
                    colonias.add(asentamiento);
                }
                if (estado.isEmpty()) {
                    estado = limpiarTextoGeografico(item.path("estado").asText(""));
                }
                if (municipio.isEmpty()) {
                    municipio = limpiarTextoGeografico(item.path("municipio").asText(""));
                }
            }

            if (colonias.isEmpty() || estado.isEmpty()) {
                return null;
            }
            if (municipio.isEmpty()) {
                municipio = estado;
            }

            return CodigoPostalResponse.builder()
                    .codigoPostal(cp)
                    .estado(normalizarEstado(estado))
                    .municipio(municipio)
                    .pais("México")
                    .colonias(new ArrayList<>(colonias))
                    .build();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("[CodigoPostal]: Proveedor primario no disponible para CP={} ({})", cp, e.getClass().getSimpleName());
            return null;
        }
    }

    private CodigoPostalResponse consultarProveedorRespaldo(String cp) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(ZIPPOPOTAM_FALLBACK_URL + cp))
                    .timeout(Duration.ofSeconds(6))
                    .header("Accept", "application/json")
                    .header("User-Agent", "GestoPagos/1.0")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }

            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode places = root.path("places");
            if (!places.isArray() || places.isEmpty()) {
                return null;
            }

            Set<String> colonias = new LinkedHashSet<>();
            String estado = "";
            for (JsonNode place : places) {
                String col = limpiarColonia(place.path("place name").asText(""));
                if (col.length() >= 3) {
                    colonias.add(col);
                }
                if (estado.isEmpty()) {
                    estado = limpiarTextoGeografico(place.path("state").asText(""));
                }
            }

            estado = normalizarEstado(estado);
            String municipio = consultarMunicipioNominatim(cp);
            if (municipio.isEmpty()) {
                municipio = estado;
            }

            if (colonias.isEmpty() || estado.isEmpty()) {
                return null;
            }

            return CodigoPostalResponse.builder()
                    .codigoPostal(cp)
                    .estado(estado)
                    .municipio(municipio)
                    .pais("México")
                    .colonias(new ArrayList<>(colonias))
                    .build();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("[CodigoPostal]: Respaldo no disponible para CP={} ({})", cp, e.getClass().getSimpleName());
            return null;
        }
    }

    private String consultarMunicipioNominatim(String cp) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(NOMINATIM_FALLBACK_URL + cp))
                    .timeout(Duration.ofSeconds(4))
                    .header("Accept", "application/json")
                    .header("User-Agent", "GestoPagos/1.0")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null) {
                return "";
            }
            JsonNode arr = objectMapper.readTree(resp.body());
            if (!arr.isArray() || arr.isEmpty()) {
                return "";
            }
            JsonNode addr = arr.get(0).path("address");
            for (String field : List.of("county", "borough", "city_district", "municipality", "city", "town")) {
                String val = limpiarTextoGeografico(addr.path(field).asText(""));
                if (val.length() >= 3) {
                    return val;
                }
            }
            return "";
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private String normalizarEstado(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.equalsIgnoreCase("Distrito Federal") || t.equalsIgnoreCase("CDMX")) {
            return "Ciudad de México";
        }
        return t;
    }

    private String limpiarColonia(String raw) {
        if (raw == null) return "";
        return raw.replace("#", "No.")
                .replaceAll("[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ\\s.,-]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String limpiarTextoGeografico(String raw) {
        if (raw == null) return "";
        return raw.replace("#", "")
                .replaceAll("[^a-zA-ZáéíóúÁÉÍÓÚñÑ\\s.,-]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
