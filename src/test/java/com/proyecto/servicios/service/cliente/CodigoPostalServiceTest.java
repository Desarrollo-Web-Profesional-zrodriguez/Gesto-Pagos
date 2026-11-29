package com.proyecto.servicios.service.cliente;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.proyecto.servicios.exception.RecursoNoEncontradoException;
import com.proyecto.servicios.exception.ReglaNegocioException;
import com.proyecto.servicios.model.cliente.CodigoPostalResponse;

class CodigoPostalServiceTest {

    private HttpClient httpClient;
    private CodigoPostalService service;

    @BeforeEach
    void setUp() {
        httpClient = mock(HttpClient.class);
        service = new CodigoPostalService(httpClient, new ObjectMapper());
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> mockHttpResponse(int status, String body) {
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(status);
        when(resp.body()).thenReturn(body);
        return resp;
    }

    @Test
    @DisplayName("Debe rechazar codigos postales que no tengan exactamente 5 digitos")
    void testCodigoPostalInvalido() {
        assertThrows(ReglaNegocioException.class, () -> service.consultarPorCodigoPostal("0310"));
        assertThrows(ReglaNegocioException.class, () -> service.consultarPorCodigoPostal("ABCDE"));
        assertThrows(ReglaNegocioException.class, () -> service.consultarPorCodigoPostal(null));
    }

    @Test
    @DisplayName("Resuelve estado, municipio y lista exclusiva de colonias desde proveedor primario SEPOMEX y usa cache")
    @SuppressWarnings("unchecked")
    void testProveedorPrimarioYCache() throws Exception {
        String sepomexJson = """
                {
                  "error": false,
                  "respuesta": {
                    "codigos_postales": [
                      {
                        "codigo_postal": "03100",
                        "asentamiento": "Del Valle Centro",
                        "municipio": "Benito Juárez",
                        "estado": "Ciudad de México"
                      },
                      {
                        "codigo_postal": "03100",
                        "asentamiento": "Insurgentes San Borja",
                        "municipio": "Benito Juárez",
                        "estado": "Ciudad de México"
                      }
                    ]
                  }
                }
                """;
        HttpResponse<String> okResp = mockHttpResponse(200, sepomexJson);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(okResp);

        CodigoPostalResponse r1 = service.consultarPorCodigoPostal("03100");
        CodigoPostalResponse r2 = service.consultarPorCodigoPostal("03100");

        assertNotNull(r1);
        assertEquals("03100", r1.getCodigoPostal());
        assertEquals("Ciudad de México", r1.getEstado());
        assertEquals("Benito Juárez", r1.getMunicipio());
        assertEquals("México", r1.getPais());
        assertEquals(2, r1.getColonias().size());
        assertTrue(r1.getColonias().contains("Del Valle Centro"));
        assertTrue(r1.getColonias().contains("Insurgentes San Borja"));
        assertEquals(r1, r2);
        verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    @DisplayName("Si falla el proveedor primario, utiliza el proveedor de respaldo y normaliza Distrito Federal a Ciudad de México")
    @SuppressWarnings("unchecked")
    void testFallbackZippopotamYNominatim() throws Exception {
        String zippoJson = """
                {
                  "post code": "06700",
                  "country": "Mexico",
                  "places": [
                    {
                      "place name": "Roma Norte",
                      "state": "Distrito Federal"
                    }
                  ]
                }
                """;
        String nominatimJson = """
                [
                  {
                    "address": {
                      "borough": "Cuauhtémoc",
                      "city": "Ciudad de México"
                    }
                  }
                ]
                """;
        HttpResponse<String> r503 = mockHttpResponse(503, "");
        HttpResponse<String> rZippo = mockHttpResponse(200, zippoJson);
        HttpResponse<String> rNom = mockHttpResponse(200, nominatimJson);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r503, rZippo, rNom);

        CodigoPostalResponse resp = service.consultarPorCodigoPostal("06700");

        assertEquals("06700", resp.getCodigoPostal());
        assertEquals("Ciudad de México", resp.getEstado());
        assertEquals("Cuauhtémoc", resp.getMunicipio());
        assertEquals(1, resp.getColonias().size());
        assertEquals("Roma Norte", resp.getColonias().get(0));
    }

    @Test
    @DisplayName("Lanza RecursoNoEncontradoException cuando el codigo postal no tiene colonias registradas")
    @SuppressWarnings("unchecked")
    void testCodigoPostalSinResultados() throws Exception {
        HttpResponse<String> r404 = mockHttpResponse(404, "{}");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r404);

        assertThrows(RecursoNoEncontradoException.class, () -> service.consultarPorCodigoPostal("00000"));
    }
}
