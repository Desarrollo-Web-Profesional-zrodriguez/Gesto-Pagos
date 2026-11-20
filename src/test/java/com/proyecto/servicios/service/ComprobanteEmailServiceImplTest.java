package com.proyecto.servicios.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.HashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.proyecto.servicios.client.BrevoEmailClient;
import com.proyecto.servicios.model.email.BrevoSendEmailRequest;
import com.proyecto.servicios.model.email.BrevoSendEmailResponse;
import com.proyecto.servicios.model.email.ComprobanteEmailResult;
import com.proyecto.servicios.model.email.ComprobantePagoEmailDto;
import com.proyecto.servicios.service.Impl.ComprobanteEmailServiceImpl;
import com.proyecto.servicios.util.LogoServicioResolver;

import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;

@ExtendWith(MockitoExtension.class)
class ComprobanteEmailServiceImplTest {

    @Mock
    private BrevoEmailClient brevoEmailClient;

    @Mock
    private LogoServicioResolver logoServicioResolver;

    @InjectMocks
    private ComprobanteEmailServiceImpl comprobanteEmailService;

    private static final String TEST_BREVO_KEY = "xkeysib-test-12345";
    private static final String SENDER_EMAIL = "soporte@servicios.com";
    private static final String SENDER_NAME = "Comprobante Digital";

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(comprobanteEmailService, "brevoApiKey", TEST_BREVO_KEY);
        ReflectionTestUtils.setField(comprobanteEmailService, "senderEmail", SENDER_EMAIL);
        ReflectionTestUtils.setField(comprobanteEmailService, "senderName", SENDER_NAME);
    }

    @Test
    @DisplayName("Escenario 1: Recarga telefonica (tipoFront=1) debe incluir Numero de Telefono en el comprobante HTML")
    void testGenerarHtmlComprobante_EscenarioTelefonico() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .servicio("Telcel")
                .producto("Recarga 100")
                .numAutorizacion("100016171")
                .montoPagado(new BigDecimal("100.00"))
                .telefono("5512345678")
                .referencia("5512345678")
                .numCuenta("8324433882000000")
                .fechaProveedor("23/Oct/2026 19:26:58")
                .legend("Conserva tu comprobante de recarga.")
                .tipoFront(1)
                .logoUrl("https://example.com/telcel.png")
                .build();

        String html = comprobanteEmailService.generarHtmlComprobante(dto);

        assertNotNull(html);
        assertTrue(html.contains("Numero de Telefono:"));
        assertTrue(html.contains("5512345678"));
        assertTrue(html.contains("100016171"));
        assertTrue(html.contains("100.00"));
        assertTrue(html.contains("Telcel"));
        assertTrue(html.contains("Aclaraciones y Soporte:"));
        assertTrue(html.contains("Conserva tu comprobante"));
        assertTrue(html.contains("PAGO EXITOSO"));
    }

    @Test
    @DisplayName("Escenario 2: Pago de servicio (Izzi, CFE) debe incluir Referencia de Pago y Telefono Asociado en el comprobante HTML")
    void testGenerarHtmlComprobante_EscenarioServicioReferencia() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .servicio("IZZI Telecom")
                .producto("Izzi Telecom")
                .numAutorizacion("100016171")
                .idTx("945875845")
                .montoPagado(new BigDecimal("151.00"))
                .comision(new BigDecimal("7.00"))
                .telefono("5512345678")
                .referencia("25720381")
                .numCuenta("8324433882000000")
                .fechaProveedor("23/Oct/2026 19:26:58")
                .legend("Para cualquier duda o aclaracion con tu pago, comunicate al servicio de Atencion a Clientes de Izzi.")
                .tipoFront(2)
                .logoUrl("https://example.com/izzi.png")
                .build();

        String html = comprobanteEmailService.generarHtmlComprobante(dto);

        assertNotNull(html);
        assertTrue(html.contains("Referencia de Pago:"));
        assertTrue(html.contains("25720381"));
        assertTrue(html.contains("Telefono Asociado:"));
        assertTrue(html.contains("5512345678"));
        assertTrue(html.contains("100016171"));
        assertTrue(html.contains("151.00"));
        assertTrue(html.contains("7.00"));
        assertTrue(html.contains("IZZI Telecom"));
        assertTrue(html.contains("945875845"));
    }

    @Test
    @DisplayName("Debe enviar el correo exitosamente a traves de Brevo v3 API")
    void testEnviarComprobantePago_Exitoso() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail("cliente@example.com")
                .destinatarioNombre("Juan Perez")
                .servicio("IZZI Telecom")
                .numAutorizacion("100016171")
                .montoPagado(new BigDecimal("151.00"))
                .telefono("5512345678")
                .referencia("25720381")
                .numCuenta("8324433882000000")
                .fechaProveedor("23/Oct/2026 19:26:58")
                .legend("Conserva tu comprobante.")
                .tipoFront(2)
                .build();

        when(logoServicioResolver.resolverUrlLogo(any(), any(), any(), any()))
                .thenReturn("https://example.com/izzi.png");

        when(brevoEmailClient.sendTransacEmail(eq(TEST_BREVO_KEY), any(BrevoSendEmailRequest.class)))
                .thenReturn(new BrevoSendEmailResponse("<msg-test-12345@smtp-relay.brevo.com>"));

        ComprobanteEmailResult result = comprobanteEmailService.enviarComprobantePago(dto);

        assertNotNull(result);
        assertTrue(result.isEnviado());
        assertEquals("<msg-test-12345@smtp-relay.brevo.com>", result.getMessageId());
        verify(brevoEmailClient).sendTransacEmail(eq(TEST_BREVO_KEY), any(BrevoSendEmailRequest.class));
    }

    @Test
    @DisplayName("Debe manejar de forma no bloqueante el error 401 de Brevo por IP no autorizada")
    void testEnviarComprobantePago_ErrorIpNoAutorizada() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail("cliente@example.com")
                .servicio("IZZI Telecom")
                .numAutorizacion("100016171")
                .montoPagado(new BigDecimal("151.00"))
                .telefono("5512345678")
                .referencia("25720381")
                .numCuenta("8324433882000000")
                .build();

        Request mockRequest = Request.create(Request.HttpMethod.POST, "/v3/smtp/email", new HashMap<>(), Request.Body.empty(), new RequestTemplate());
        String errorJson = "{\"message\":\"We have detected you are using an unrecognised IP address 187.140.51.171.\",\"code\":\"unauthorized\"}";

        FeignException.Unauthorized unauthorizedException = new FeignException.Unauthorized(
                "Unauthorized", mockRequest, errorJson.getBytes(), new HashMap<>()
        );

        when(brevoEmailClient.sendTransacEmail(eq(TEST_BREVO_KEY), any(BrevoSendEmailRequest.class)))
                .thenThrow(unauthorizedException);

        ComprobanteEmailResult result = comprobanteEmailService.enviarComprobantePago(dto);

        assertNotNull(result);
        assertFalse(result.isEnviado());
        assertTrue(result.getErrorDetalle().contains("IP no autorizada en Brevo"));
    }

    @Test
    @DisplayName("No debe enviar correo si el destinatario viene vacio o nulo")
    void testEnviarComprobantePago_SinDestinatario() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail(null)
                .servicio("IZZI Telecom")
                .build();

        ComprobanteEmailResult result = comprobanteEmailService.enviarComprobantePago(dto);

        assertNotNull(result);
        assertFalse(result.isEnviado());
        assertTrue(result.getMensaje().contains("No hay correo"));
    }

    @Test
    @DisplayName("Escenario 3: Ticket de pago fallido (exitoso=false, codigo=-1) incluye UPC, codigo -1 y aviso de saldo intacto")
    void testGenerarHtmlComprobante_PagoFallidoMenosUno() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail("cliente@example.com")
                .servicio("CFE")
                .producto("Pago CFE")
                .upc("UPC9876543")
                .numCuenta("8324433882000000")
                .referencia("25720381")
                .montoPagado(new BigDecimal("150.00"))
                .saldoDisponibleActual(new BigDecimal("1000.00"))
                .exitoso(false)
                .codigoRespuesta("-1")
                .motivoRechazo("Código -1 (GestoPago): No autorizado")
                .tipoFront(2)
                .build();

        String html = comprobanteEmailService.generarHtmlComprobante(dto);

        assertNotNull(html);
        assertTrue(html.contains("PAGO FALLIDO"));
        assertTrue(html.contains("UPC9876543"));
        assertTrue(html.contains("-1"));
        assertTrue(html.contains("Sin Cargo Aplicado"));
        assertTrue(html.contains("Retenci&oacute;n liberada"));
        assertTrue(html.contains("Aclaraciones y Soporte:"));
        assertTrue(html.contains("55 5727 0000"));
        int ocurrenciasNoAutorizado = html.toUpperCase().split("NO AUTORIZAD", -1).length - 1;
        assertEquals(1, ocurrenciasNoAutorizado, "NO AUTORIZADO solo debe mostrarse una vez en el ticket fallido");
    }

    @Test
    @DisplayName("Sintetiza volcado tecnico validIPS / IP_OCULTA de GestoPago en un mensaje ejecutivo de una linea")
    void testGenerarHtmlComprobante_SintetizaVolcadoTecnicoValidIps() {
        String rawDump = "Código 55 (GestoPago): {validationCompleted=false, codigoDispositivo=GPS83-TPV-99, "
                + "IP=187.243.48.32, isValid=false, validIPS=(83): [[189.203.1.1],[189.203.1.2]], "
                + "message=Origen Valido, idDistribuidor=83}";
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail("cliente@example.com")
                .servicio("CFE")
                .producto("Recibo CFE")
                .upc("UPC5511223")
                .numCuenta("8324433882000000")
                .referencia("25720381")
                .montoPagado(new BigDecimal("150.00"))
                .exitoso(false)
                .codigoRespuesta("55")
                .motivoRechazo(rawDump)
                .tipoFront(2)
                .build();

        String html = comprobanteEmailService.generarHtmlComprobante(dto);

        assertFalse(html.contains("validIPS"));
        assertFalse(html.contains("IP_OCULTA"));
        assertFalse(html.contains("validationCompleted"));
        assertTrue(html.contains("Origen de conexi"));
    }

    @Test
    @DisplayName("Producto PIN / Entretenimiento (Amazon) no muestra el telefono comodin #1111111111 en el comprobante")
    void testGenerarHtmlComprobante_PinSinTelefonoReal_OcultaComodin() {
        ComprobantePagoEmailDto dto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail("cliente@example.com")
                .servicio("Amazon")
                .producto("Amazon $100")
                .numAutorizacion("987308176")
                .upc("UPC1234567")
                .numCuenta("8324433882001296")
                .telefono("#1111111111")
                .referencia("#1111111111")
                .pin("SIM-37CD-S3J4-XBXK")
                .montoPagado(new BigDecimal("100.00"))
                .tipoFront(1)
                .build();

        String html = comprobanteEmailService.generarHtmlComprobante(dto);

        assertNotNull(html);
        assertTrue(html.contains("SIM-37CD-S3J4-XBXK"));
        assertFalse(html.contains("#1111111111"));
        assertFalse(html.contains("1111111111"));
        assertFalse(html.contains("Numero de Telefono:"));
    }
}
