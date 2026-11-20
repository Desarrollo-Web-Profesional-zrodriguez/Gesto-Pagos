package com.proyecto.servicios.service.Impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.proyecto.servicios.entity.cliente.Cliente;
import com.proyecto.servicios.entity.cliente.Cuenta;
import com.proyecto.servicios.entity.cliente.SesionLogin;
import com.proyecto.servicios.entity.cliente.UsuarioLogin;
import com.proyecto.servicios.entity.gestopago.EstatusTransaccion;
import com.proyecto.servicios.entity.gestopago.GestoPagoTransaccion;
import com.proyecto.servicios.exception.AutenticacionException;
import com.proyecto.servicios.exception.CatalogoCodigoError;
import com.proyecto.servicios.exception.ClienteNoEncontradoException;
import com.proyecto.servicios.exception.CuentaNoEncontradaException;
import com.proyecto.servicios.exception.RecursoNoEncontradoException;
import com.proyecto.servicios.exception.ReglaNegocioException;
import com.proyecto.servicios.model.email.ComprobanteEmailResult;
import com.proyecto.servicios.model.email.ComprobantePagoEmailDto;
import com.proyecto.servicios.model.gestopago.catalogo.ProductCategorizedResponse;
import com.proyecto.servicios.model.gestopago.catalogo.ProductItemDto;
import com.proyecto.servicios.model.gestopago.catalogo.ProductListResponse;
import com.proyecto.servicios.model.gestopago.transaccion.PagoEstatusResponse;
import com.proyecto.servicios.model.gestopago.transaccion.PagoServicioRequest;
import com.proyecto.servicios.model.gestopago.transaccion.PagoServicioResponse;
import com.proyecto.servicios.model.gestopago.transaccion.RespuestaSendTx;
import com.proyecto.servicios.model.gestopago.transaccion.SendTxPayloadDto;
import com.proyecto.servicios.model.gestopago.transaccion.SendTxXmlResponse;
import com.proyecto.servicios.model.gestopago.transaccion.ValidarReferenciaRequest;
import com.proyecto.servicios.model.gestopago.transaccion.ValidarReferenciaResponse;
import com.proyecto.servicios.repositorys.cliente.ClienteRepository;
import com.proyecto.servicios.repositorys.cliente.CuentaRepository;
import com.proyecto.servicios.repositorys.cliente.SesionLoginRepository;
import com.proyecto.servicios.repositorys.cliente.UsuarioLoginRepository;
import com.proyecto.servicios.repositorys.gestopago.GestoPagoTransaccionRepository;
import com.proyecto.servicios.service.ComprobanteEmailService;
import com.proyecto.servicios.service.GestoPagoSendTxGateway;
import com.proyecto.servicios.service.PagoLedgerService;
import com.proyecto.servicios.service.PagoLedgerService.Reserva;
import com.proyecto.servicios.service.PagoLedgerService.SaldosFinales;
import com.proyecto.servicios.service.PagoServicioService;
import com.proyecto.servicios.service.ProductoService;
import com.proyecto.servicios.service.cliente.util.GoogleAuthenticatorUtil;
import com.proyecto.servicios.util.AesEncryption;
import com.proyecto.servicios.util.DatosSensibles;
import com.proyecto.servicios.util.LogoServicioResolver;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Orquesta el flujo completo de un pago:
 * validación (catálogo, monto, cuenta, cliente, 2FA) -> cifrado -> reserva atómica del saldo ->
 * llamada a sendTx (fuera de transacción) -> cierre según veredicto (confirmar / liberar / conciliar).
 *
 * <p>No es transaccional a nivel global a propósito: cada paso monetario es una transacción corta
 * en {@link PagoLedgerService}, de modo que nunca se mantienen locks ni conexiones durante la llamada HTTP externa.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PagoServicioServiceImpl implements PagoServicioService {

    private static final DateTimeFormatter HORA_LOCAL_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final java.security.SecureRandom SECURE_RANDOM = new java.security.SecureRandom();
    private static final String TELEFONO_DEFECTO_SERVICIOS = "1111111111";
    private static final String TELEFONO_DEFECTO_PIN = "#1111111111";
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final int MINUTOS_INACTIVIDAD_SESION = 5;

    private final CuentaRepository cuentaRepository;
    private final ClienteRepository clienteRepository;
    private final UsuarioLoginRepository usuarioLoginRepository;
    private final SesionLoginRepository sesionLoginRepository;
    private final ProductoService productoService;
    private final PagoLedgerService ledger;
    private final GestoPagoSendTxGateway sendTxGateway;
    private final GestoPagoTransaccionRepository transaccionRepository;
    private final ComprobanteEmailService comprobanteEmailService;
    private final LogoServicioResolver logoServicioResolver;
    private final ObjectMapper objectMapper;

    @Value("${gestopago.aes.secret-key}")
    private String aesSecretKey;

    @Value("${gestopago.aes.iv}")
    private String aesIv;

    @Value("${gestopago.service.unidad:083}")
    private String unidadNegocio;

    /** Rango permitido para productos de monto abierto (precio 0 / nulo en el catálogo). */
    @Value("${gestopago.pago.monto-minimo:1.00}")
    private BigDecimal montoMinimoAbierto = new BigDecimal("1.00");

    @Value("${gestopago.pago.monto-maximo:10000.00}")
    private BigDecimal montoMaximoAbierto = new BigDecimal("10000.00");

    @Override
    public ValidarReferenciaResponse validarReferencia(ValidarReferenciaRequest request) {
        String numCuenta = request.getNumCuenta().trim();
        String cuentaLog = DatosSensibles.enmascararCuenta(numCuenta);

        ProductItemDto productoCatalogo = validarServicioYProductoEnCatalogo(request.getIdServicio(), request.getIdProducto());

        boolean esTipoFront1 = Integer.valueOf(1).equals(productoCatalogo.getTipoFront());
        boolean esPinOEntretenimiento = Integer.valueOf(10).equals(productoCatalogo.getIdCatTipoServicio())
                || Integer.valueOf(11).equals(productoCatalogo.getIdCatTipoServicio());

        String telefonoEntrada = request.getTelefono() != null ? request.getTelefono().trim() : "";
        String referenciaEntrada = request.getReferencia() != null ? request.getReferencia().trim() : "";
        String referenciaNormalizada;
        String telefonoNormalizado;

        if (!esTipoFront1) {
            if (referenciaEntrada.isEmpty()
                    || referenciaEntrada.length() < 4
                    || !referenciaEntrada.matches("^[a-zA-Z0-9]{4,100}$")
                    || referenciaEntrada.matches("^0+$")) {
                throw new ReglaNegocioException(CatalogoCodigoError.GESTOPAGO_55_REFERENCIA_INVALIDA,
                        "La referencia ingresada no cumple con el formato valido para el servicio " + productoCatalogo.getServicio());
            }
            referenciaNormalizada = referenciaEntrada;
            telefonoNormalizado = !telefonoEntrada.isEmpty() ? telefonoEntrada : TELEFONO_DEFECTO_SERVICIOS;
        } else if (esPinOEntretenimiento) {
            telefonoNormalizado = !telefonoEntrada.isEmpty() ? telefonoEntrada : TELEFONO_DEFECTO_PIN;
            referenciaNormalizada = !referenciaEntrada.isEmpty() ? referenciaEntrada : telefonoNormalizado;
        } else {
            String soloDigitos = telefonoEntrada.startsWith("#") ? telefonoEntrada.substring(1) : telefonoEntrada;
            if (!soloDigitos.matches("^\\d{10}$") || soloDigitos.matches("^0{10}$")) {
                throw new ReglaNegocioException(CatalogoCodigoError.GESTOPAGO_55_REFERENCIA_INVALIDA,
                        "El numero telefonico de 10 digitos ingresado no es valido para el servicio " + productoCatalogo.getServicio());
            }
            telefonoNormalizado = soloDigitos;
            referenciaNormalizada = !referenciaEntrada.isEmpty() ? referenciaEntrada : soloDigitos;
        }

        Cuenta cuenta = cuentaRepository.findByNumeroCuenta(numCuenta)
                .orElseThrow(() -> new CuentaNoEncontradaException(cuentaLog));
        if (!"ACTIVA".equalsIgnoreCase(cuenta.getEstatus())) {
            throw new ReglaNegocioException(CatalogoCodigoError.CUENTA_INACTIVA,
                    "La cuenta " + cuentaLog + " no se encuentra activa");
        }

        Cliente cliente = clienteRepository.findByCuentasNumeroCuenta(numCuenta)
                .orElseThrow(() -> new ClienteNoEncontradoException(
                        "No se encontro cliente titular asociado a la cuenta: " + cuentaLog));
        if (!Boolean.TRUE.equals(cliente.getActivo())) {
            throw new ReglaNegocioException(CatalogoCodigoError.CLIENTE_INACTIVO,
                    "El cliente titular de la cuenta se encuentra inactivo");
        }

        BigDecimal saldoDisponible = (cuenta.getSaldo() != null && cuenta.getSaldo().getSaldoDisponible() != null)
                ? BigDecimal.valueOf(cuenta.getSaldo().getSaldoDisponible()).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        BigDecimal precioCatalogo = productoCatalogo.getPrecio() != null
                ? productoCatalogo.getPrecio().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean esPrecioFijo = (productoCatalogo.getTipoFront() == null || Integer.valueOf(1).equals(productoCatalogo.getTipoFront()))
                && productoCatalogo.getPrecio() != null && productoCatalogo.getPrecio().signum() > 0;

        BigDecimal montoValidado = null;
        if (request.getMonto() != null) {
            montoValidado = request.getMonto().setScale(2, RoundingMode.HALF_UP);
            validarMontoContraCatalogo(productoCatalogo, montoValidado);
        } else if (esPrecioFijo) {
            montoValidado = precioCatalogo;
        }

        BigDecimal comisionEstimada = (!esTipoFront1 && precioCatalogo.signum() > 0)
                ? precioCatalogo
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean saldoSuficiente = montoValidado == null || saldoDisponible.compareTo(montoValidado) >= 0;

        String urlReferenciaAyuda = Boolean.TRUE.equals(productoCatalogo.getShowAyuda())
                ? logoServicioResolver.resolverUrlReferenciaPuntoRed(productoCatalogo.getIdServicio())
                : null;

        return ValidarReferenciaResponse.builder()
                .valida(true)
                .mensaje("Referencia validada correctamente para " + productoCatalogo.getServicio())
                .idServicio(productoCatalogo.getIdServicio())
                .servicio(productoCatalogo.getServicio())
                .idProducto(productoCatalogo.getIdProducto())
                .producto(productoCatalogo.getProducto())
                .tipoFront(productoCatalogo.getTipoFront())
                .idCatTipoServicio(productoCatalogo.getIdCatTipoServicio())
                .tipoReferencia(productoCatalogo.getTipoReferencia())
                .hasDigitoVerificador(productoCatalogo.getHasDigitoVerificador())
                .legend(productoCatalogo.getLegend())
                .urlLogo(productoCatalogo.getUrlLogo())
                .urlReferenciaAyuda(urlReferenciaAyuda)
                .referenciaNormalizada(referenciaNormalizada)
                .telefonoNormalizado(telefonoNormalizado)
                .precioCatalogo(precioCatalogo)
                .comisionEstimada(comisionEstimada)
                .montoValidado(montoValidado)
                .totalEstimado(montoValidado)
                .numCuentaEnmascarada(cuentaLog)
                .saldoDisponibleActual(saldoDisponible)
                .saldoSuficiente(saldoSuficiente)
                .fechaVerificacion(LocalDateTime.now())
                .build();
    }

    @Override
    public PagoServicioResponse procesarPago(PagoServicioRequest request, String idempotencyKey) {
        String numCuenta = request.getNumCuenta().trim();
        String cuentaLog = DatosSensibles.enmascararCuenta(numCuenta);
        String claveIdempotencia = normalizarIdempotencyKey(idempotencyKey);
        log.info("[PagoServicio]: Iniciando solicitud de pago cuenta={}, idServicio={}, idProducto={}, monto={}",
                cuentaLog, request.getIdServicio(), request.getIdProducto(), request.getMonto());

        // 1. Servicio y producto deben existir en el catálogo (/productos)
        ProductItemDto productoCatalogo = validarServicioYProductoEnCatalogo(request.getIdServicio(), request.getIdProducto());

        // 2. El monto debe ser el permitido por el catálogo (nunca se confía en el monto del cliente)
        BigDecimal montoPago = request.getMonto().setScale(2, RoundingMode.HALF_UP);
        validarMontoContraCatalogo(productoCatalogo, montoPago);

        // 3. Cuenta existente y activa
        Cuenta cuenta = cuentaRepository.findByNumeroCuenta(numCuenta)
                .orElseThrow(() -> new CuentaNoEncontradaException(cuentaLog));
        if (!"ACTIVA".equalsIgnoreCase(cuenta.getEstatus())) {
            throw new ReglaNegocioException(CatalogoCodigoError.CUENTA_INACTIVA, "La cuenta " + cuentaLog + " no se encuentra activa");
        }

        // 4. Cliente titular existente y activo
        Cliente cliente = clienteRepository.findByCuentasNumeroCuenta(numCuenta)
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro cliente titular asociado a la cuenta: " + cuentaLog));
        if (!Boolean.TRUE.equals(cliente.getActivo())) {
            throw new ReglaNegocioException(CatalogoCodigoError.CLIENTE_INACTIVO, "El cliente titular de la cuenta se encuentra inactivo");
        }

        // 5. Identidad del titular: 2FA (biometría facial / sesión activa / contraseña)
        validarAutenticacion2FA(cliente, request.getCodigo2fa());

        // 6. Construir y cifrar el payload ANTES de tocar el saldo (si falla, no hay nada que revertir)
        String horaLocal = LocalDateTime.now().format(HORA_LOCAL_FORMATTER);
        String upc = RandomStringUtils.random(10, 0, 0, true, true, null, SECURE_RANDOM);
        boolean esTipoFront1 = Integer.valueOf(1).equals(productoCatalogo.getTipoFront());
        boolean esPinOEntretenimiento = Integer.valueOf(10).equals(productoCatalogo.getIdCatTipoServicio())
                || Integer.valueOf(11).equals(productoCatalogo.getIdCatTipoServicio());

        String telefonoEntrada = request.getTelefono() != null ? request.getTelefono().trim() : "";
        String referenciaEntrada = request.getReferencia() != null ? request.getReferencia().trim() : "";
        String telefono;
        String referencia;
        String telefonoPayload;
        String referenciaPayload;
        BigDecimal montoPagoPayload;

        if (esTipoFront1) {
            // Segun especificacion PuntoRed:
            // - idCatTipoServicio 10 / 11 (Prepago / Entretenimiento / Gift Card): telefono fijo "#1111111111"
            // - Resto de tipoFront 1 (Recargas): telefono de 10 digitos obligatorio; no se envia referencia ni montoPago
            if (esPinOEntretenimiento) {
                telefonoPayload = TELEFONO_DEFECTO_PIN;
                telefono = !telefonoEntrada.isEmpty() ? telefonoEntrada : TELEFONO_DEFECTO_PIN;
            } else {
                String soloDigitos = telefonoEntrada.startsWith("#") ? telefonoEntrada.substring(1) : telefonoEntrada;
                if (!soloDigitos.matches("^\\d{10}$")) {
                    throw new ReglaNegocioException(CatalogoCodigoError.DATOS_ENTRADA_INVALIDOS,
                            "El telefono de 10 digitos es obligatorio para recargas telefonicas (tipoFront 1)");
                }
                telefonoPayload = soloDigitos;
                telefono = soloDigitos;
            }
            referenciaPayload = null;
            montoPagoPayload = null;
            referencia = !referenciaEntrada.isEmpty() ? referenciaEntrada : telefonoPayload;
        } else {
            // Segun especificacion PuntoRed:
            // - tipoFront 2 (Pago de servicios): referencia y montoPago son obligatorios; telefono fijo "1111111111"
            if (referenciaEntrada.isEmpty()) {
                throw new ReglaNegocioException(CatalogoCodigoError.DATOS_ENTRADA_INVALIDOS,
                        "La referencia es obligatoria para el pago de servicios (tipoFront 2)");
            }
            telefonoPayload = TELEFONO_DEFECTO_SERVICIOS;
            telefono = !telefonoEntrada.isEmpty() ? telefonoEntrada : TELEFONO_DEFECTO_SERVICIOS;
            referenciaPayload = referenciaEntrada;
            referencia = referenciaEntrada;
            montoPagoPayload = montoPago;
        }

        SendTxPayloadDto payload = SendTxPayloadDto.builder()
                .idProducto(request.getIdProducto())
                .idServicio(request.getIdServicio())
                .telefono(telefonoPayload)
                .referencia(referenciaPayload)
                .horaLocal(horaLocal)
                .montoPago(montoPagoPayload)
                .upc(upc)
                .unidad(unidadNegocio)
                .build();

        String jsonPayload;
        String encryptedPayload;
        try {
            jsonPayload = objectMapper.writeValueAsString(payload);
            encryptedPayload = AesEncryption.AESCipher(AesEncryption.Mode.ENCRYPT.name(), jsonPayload, aesIv, aesSecretKey);
        } catch (Exception e) {
            log.error("[PagoServicio]: Fallo al cifrar el payload UPC={} ({})", upc, e.getClass().getSimpleName());
            throw new ReglaNegocioException(CatalogoCodigoError.ERROR_CIFRADO_AES, CatalogoCodigoError.ERROR_CIFRADO_AES.getDescripcion());
        }
        if (encryptedPayload == null || encryptedPayload.isBlank()) {
            throw new ReglaNegocioException(CatalogoCodigoError.ERROR_CIFRADO_AES, CatalogoCodigoError.ERROR_CIFRADO_AES.getDescripcion());
        }

        // 7. Reserva atómica: bloqueo de saldo + anti-duplicados + saldo suficiente + retención + registro PROCESANDO
        GestoPagoTransaccion registro = GestoPagoTransaccion.builder()
                .upc(upc)
                .numeroCuenta(numCuenta)
                .idServicio(request.getIdServicio())
                .idProducto(request.getIdProducto())
                .telefono(telefono)
                .referencia(referencia)
                .monto(montoPago)
                .horaLocal(horaLocal)
                .unidad(unidadNegocio)
                .payloadJson(jsonPayload)
                .payloadCifrado(encryptedPayload)
                .idempotencyKey(claveIdempotencia)
                .huella(calcularHuella(numCuenta, request, telefono, referencia, montoPago))
                .estatus(EstatusTransaccion.PROCESANDO.name())
                .build();
        Reserva reserva = ledger.reservar(registro);

        // 8. Llamada al proveedor (sin transacción abierta). Devuelve un veredicto, nunca lanza.
        RespuestaSendTx respuesta = sendTxGateway.ejecutar(encryptedPayload, upc);

        return switch (respuesta.veredicto()) {
            case EXITO -> cerrarComoExitosa(request, cliente, productoCatalogo, numCuenta, upc, horaLocal,
                    montoPago, telefono, referencia, reserva, respuesta);
            case RECHAZADO -> {
                ledger.liberarRetencion(numCuenta, upc, respuesta);
                PagoServicioResponse ticketFallido = construirYEnviarTicketRechazo(
                        request, cliente, productoCatalogo, numCuenta, upc, horaLocal,
                        montoPago, telefono, referencia, reserva, respuesta);
                throw excepcionPorRechazo(respuesta).conComprobante(ticketFallido);
            }
            case INDETERMINADO -> {
                ledger.marcarPendiente(upc, respuesta);
                throw new ReglaNegocioException(CatalogoCodigoError.PAGO_PENDIENTE_CONCILIACION,
                        CatalogoCodigoError.PAGO_PENDIENTE_CONCILIACION.getDescripcion()
                                + ". Referencia de seguimiento (UPC): " + upc);
            }
        };
    }

    private PagoServicioResponse cerrarComoExitosa(PagoServicioRequest request, Cliente cliente, ProductItemDto productoCatalogo,
                                                    String numCuenta, String upc, String horaLocal, BigDecimal montoPago,
                                                    String telefono, String referencia, Reserva reserva, RespuestaSendTx respuesta) {
        SendTxXmlResponse xml = respuesta.parsed();

        // Fase 2: el proveedor ya aplicó el cargo. Si el commit local falla, NO se revierte nada:
        // la transacción queda PROCESANDO con la retención y el job de conciliación la cerrará.
        BigDecimal saldoContable = null;
        BigDecimal saldoDisponible = reserva.saldoDisponibleRetenido();
        try {
            SaldosFinales finales = ledger.confirmarExito(numCuenta, upc, respuesta);
            saldoContable = finales.saldoContable();
            saldoDisponible = finales.saldoDisponible();
        } catch (Exception e) {
            log.error("[PagoServicio CRITICO]: Proveedor aplico UPC={} pero no se pudo confirmar localmente ({}). Se conciliara.",
                    upc, e.getClass().getSimpleName());
        }

        BigDecimal comisionProveedor = parsearDecimalSeguro(xml.getComision());
        String idTx = extraerIdTxXml(xml);
        String pin = (xml.getMensaje() != null) ? xml.getMensaje().getPin() : null;
        String legend = resolverLeyendaComprobante(xml, productoCatalogo, true);
        String textoProveedor = respuesta.texto() != null ? respuesta.texto() : "Sin mensaje del proveedor";

        log.info("[PagoServicio]: Pago exitoso cuenta={}, UPC={}, ID_TX={}, NUM_AUTORIZACION={}",
                DatosSensibles.enmascararCuenta(numCuenta), upc, idTx, xml.getNumAutorizacion());

        String urlLogo = productoCatalogo.getUrlLogo();
        if (urlLogo == null || urlLogo.trim().isEmpty()) {
            urlLogo = logoServicioResolver.resolverUrlLogo(productoCatalogo.getServicio(), productoCatalogo.getProducto(),
                    request.getIdServicio(), request.getIdProducto());
        }

        // Comprobante por correo (no bloqueante: un fallo de Brevo jamás afecta un pago ya aplicado)
        String emailDestino = resolverEmailDestino(request.getCorreoElectronico(), cliente.getCorreoElectronico());
        String nombreCliente = ((cliente.getNombre() != null ? cliente.getNombre() : "") + " "
                + (cliente.getApellidoPaterno() != null ? cliente.getApellidoPaterno() : "")).trim();
        String telefonoVisible = limpiarIdentificadorVisible(telefono);
        String referenciaVisible = limpiarIdentificadorVisible(referencia);

        ComprobantePagoEmailDto emailDto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail(emailDestino)
                .destinatarioNombre(!nombreCliente.isEmpty() ? nombreCliente : "Estimado Cliente")
                .numAutorizacion(xml.getNumAutorizacion())
                .idTx(idTx)
                .upc(upc)
                .numCuenta(numCuenta)
                .idServicio(request.getIdServicio())
                .servicio(productoCatalogo.getServicio())
                .idProducto(request.getIdProducto())
                .producto(productoCatalogo.getProducto())
                .telefono(telefonoVisible)
                .referencia(referenciaVisible)
                .montoPagado(montoPago)
                .comision(comisionProveedor)
                .pin(pin != null && !pin.trim().isEmpty() ? pin.trim() : null)
                .legend(legend)
                .fechaProveedor(xml.getFecha())
                .horaLocal(horaLocal)
                .logoUrl(urlLogo)
                .tipoFront(productoCatalogo.getTipoFront())
                .build();

        ComprobanteEmailResult emailResult = null;
        try {
            emailResult = comprobanteEmailService.enviarComprobantePago(emailDto);
        } catch (Exception e) {
            log.error("[PagoServicio]: Error no bloqueante al enviar comprobante ({})", e.getClass().getSimpleName());
        }
        boolean emailEnviado = emailResult != null && emailResult.isEnviado();
        String messageId = emailResult != null ? emailResult.getMessageId() : null;

        return PagoServicioResponse.builder()
                .exitoso(true)
                .codigo("01")
                .mensaje("Pago Exitoso")
                .detalleProveedor(textoProveedor)
                .idTx(idTx)
                .numAutorizacion(xml.getNumAutorizacion())
                .upc(upc)
                .numCuenta(numCuenta)
                .idServicio(request.getIdServicio())
                .servicio(productoCatalogo.getServicio())
                .idProducto(request.getIdProducto())
                .producto(productoCatalogo.getProducto())
                .telefono(telefonoVisible)
                .referencia(referenciaVisible)
                .montoPagado(montoPago)
                .comision(comisionProveedor)
                .saldoAnterior(reserva.saldoAnterior())
                .saldoDisponibleActual(saldoDisponible)
                .saldoContableActual(saldoContable)
                .pin(pin != null && !pin.trim().isEmpty() ? pin.trim() : null)
                .legend(legend != null && !legend.trim().isEmpty() ? legend.trim() : null)
                .horaLocal(horaLocal)
                .fechaProveedor(xml.getFecha())
                .urlLogo(urlLogo)
                .emailEnviado(emailEnviado)
                .emailMessageId(messageId)
                .build();
    }

    private PagoServicioResponse construirYEnviarTicketRechazo(
            PagoServicioRequest request,
            Cliente cliente,
            ProductItemDto productoCatalogo,
            String numCuenta,
            String upc,
            String horaLocal,
            BigDecimal montoPago,
            String telefono,
            String referencia,
            Reserva reserva,
            RespuestaSendTx respuesta) {

        SendTxXmlResponse xml = respuesta.parsed();
        String codigoRechazo = (respuesta.codigo() != null && !respuesta.codigo().isBlank())
                ? respuesta.codigo().trim()
                : "-1";
        String detalleRespuesta = DatosSensibles.sintetizarRespuestaProveedor(codigoRechazo, respuesta.texto());

        String idTx = xml != null ? extraerIdTxXml(xml) : null;
        String fechaProveedor = xml != null ? xml.getFecha() : null;
        String legend = resolverLeyendaComprobante(xml, productoCatalogo, false);

        String urlLogo = productoCatalogo.getUrlLogo();
        if (urlLogo == null || urlLogo.trim().isEmpty()) {
            urlLogo = logoServicioResolver.resolverUrlLogo(
                    productoCatalogo.getServicio(),
                    productoCatalogo.getProducto(),
                    request.getIdServicio(),
                    request.getIdProducto());
        }

        String emailDestino = resolverEmailDestino(request.getCorreoElectronico(), cliente.getCorreoElectronico());
        String nombreCliente = ((cliente.getNombre() != null ? cliente.getNombre() : "") + " "
                + (cliente.getApellidoPaterno() != null ? cliente.getApellidoPaterno() : "")).trim();
        String telefonoVisible = limpiarIdentificadorVisible(telefono);
        String referenciaVisible = limpiarIdentificadorVisible(referencia);

        ComprobantePagoEmailDto emailDto = ComprobantePagoEmailDto.builder()
                .destinatarioEmail(emailDestino)
                .destinatarioNombre(!nombreCliente.isEmpty() ? nombreCliente : "Estimado Cliente")
                .numAutorizacion("NO AUTORIZADO")
                .idTx(idTx)
                .upc(upc)
                .numCuenta(numCuenta)
                .idServicio(request.getIdServicio())
                .servicio(productoCatalogo.getServicio())
                .idProducto(request.getIdProducto())
                .producto(productoCatalogo.getProducto())
                .telefono(telefonoVisible)
                .referencia(referenciaVisible)
                .montoPagado(montoPago)
                .legend(legend)
                .fechaProveedor(fechaProveedor)
                .horaLocal(horaLocal)
                .logoUrl(urlLogo)
                .tipoFront(productoCatalogo.getTipoFront())
                .exitoso(false)
                .codigoRespuesta(codigoRechazo)
                .motivoRechazo(detalleRespuesta)
                .saldoDisponibleActual(reserva.saldoAnterior())
                .build();

        ComprobanteEmailResult emailResult = null;
        try {
            emailResult = comprobanteEmailService.enviarComprobantePago(emailDto);
        } catch (Exception e) {
            log.error("[PagoServicio]: Error no bloqueante al enviar ticket de rechazo ({})", e.getClass().getSimpleName());
        }
        boolean emailEnviado = emailResult != null && emailResult.isEnviado();
        String messageId = emailResult != null ? emailResult.getMessageId() : null;

        return PagoServicioResponse.builder()
                .exitoso(false)
                .codigo(codigoRechazo)
                .mensaje("Ticket de Pago Fallido (Código " + codigoRechazo + ")")
                .detalleProveedor(detalleRespuesta)
                .idTx(idTx)
                .numAutorizacion("NO AUTORIZADO")
                .upc(upc)
                .numCuenta(numCuenta)
                .idServicio(request.getIdServicio())
                .servicio(productoCatalogo.getServicio())
                .idProducto(request.getIdProducto())
                .producto(productoCatalogo.getProducto())
                .telefono(telefonoVisible)
                .referencia(referenciaVisible)
                .montoPagado(montoPago)
                .saldoAnterior(reserva.saldoAnterior())
                .saldoDisponibleActual(reserva.saldoAnterior())
                .legend(legend)
                .horaLocal(horaLocal)
                .fechaProveedor(fechaProveedor)
                .urlLogo(urlLogo)
                .emailEnviado(emailEnviado)
                .emailMessageId(messageId)
                .build();
    }

    private ReglaNegocioException excepcionPorRechazo(RespuestaSendTx respuesta) {
        if (respuesta.esRechazoExplicitoDelProveedor()) {
            return ReglaNegocioException.desdeGestoPago(respuesta.codigo(), respuesta.texto());
        }
        CatalogoCodigoError error = respuesta.errorInterno() != null
                ? respuesta.errorInterno()
                : CatalogoCodigoError.ERROR_COMUNICACION_GESTOPAGO;
        return new ReglaNegocioException(error, error.getDescripcion());
    }

    @Override
    public List<GestoPagoTransaccion> obtenerHistorialPorCuenta(String numeroCuenta) {
        List<GestoPagoTransaccion> historial = transaccionRepository.findByNumeroCuentaOrderByFechaCreacionDesc(numeroCuenta.trim());
        if (historial == null || historial.isEmpty()) {
            return historial;
        }

        List<ProductItemDto> catalogo = obtenerCatalogoPlanoSilencioso();
        Map<String, ProductItemDto> porServicioYProducto = catalogo.stream()
                .filter(p -> p.getIdServicio() != null && p.getIdProducto() != null)
                .collect(Collectors.toMap(
                        p -> p.getIdServicio() + ":" + p.getIdProducto(),
                        Function.identity(),
                        (a, b) -> a
                ));
        Map<Long, ProductItemDto> porServicio = catalogo.stream()
                .filter(p -> p.getIdServicio() != null)
                .collect(Collectors.toMap(
                        ProductItemDto::getIdServicio,
                        Function.identity(),
                        (a, b) -> a
                ));

        for (GestoPagoTransaccion tx : historial) {
            ProductItemDto prod = porServicioYProducto.get(tx.getIdServicio() + ":" + tx.getIdProducto());
            if (prod == null) {
                prod = porServicio.get(tx.getIdServicio());
            }

            if (prod != null) {
                tx.setServicio(prod.getServicio());
                tx.setProducto(prod.getProducto());
                String logo = (prod.getUrlLogo() != null && !prod.getUrlLogo().trim().isEmpty())
                        ? prod.getUrlLogo()
                        : logoServicioResolver.resolverUrlLogo(prod.getServicio(), prod.getProducto(), tx.getIdServicio(), tx.getIdProducto());
                tx.setUrlLogo(logo);
                if (tx.getLegend() == null || tx.getLegend().trim().isEmpty()) {
                    tx.setLegend(resolverLeyendaComprobante(null, prod, EstatusTransaccion.EXITOSA.name().equalsIgnoreCase(tx.getEstatus())));
                }
            } else {
                tx.setServicio("Servicio #" + tx.getIdServicio());
                tx.setProducto("Producto #" + tx.getIdProducto());
                tx.setUrlLogo(logoServicioResolver.resolverUrlLogo(null, null, tx.getIdServicio(), tx.getIdProducto()));
                if (tx.getLegend() == null || tx.getLegend().trim().isEmpty()) {
                    tx.setLegend(construirLeyendaPorDefecto(tx.getServicio(), EstatusTransaccion.EXITOSA.name().equalsIgnoreCase(tx.getEstatus())));
                }
            }
            if (EstatusTransaccion.RECHAZADA.name().equalsIgnoreCase(tx.getEstatus())
                    && tx.getMensajeRespuesta() != null) {
                tx.setMensajeRespuesta(DatosSensibles.sintetizarRespuestaProveedor(
                        tx.getCodigoRespuesta(), tx.getMensajeRespuesta()));
            }
        }
        return historial;
    }

    private List<ProductItemDto> obtenerCatalogoPlanoSilencioso() {
        try {
            ProductCategorizedResponse catalogo = productoService.obtenerProductosCategorizados();
            if (catalogo != null && catalogo.getCategorias() != null && !catalogo.getCategorias().isEmpty()) {
                return catalogo.getCategorias().values().stream()
                        .flatMap(Collection::stream)
                        .toList();
            }
        } catch (Exception e) {
            log.debug("[PagoServicio]: No se pudo consultar el catalogo para enriquecer historial ({})", e.getMessage());
        }
        return Collections.emptyList();
    }

    @Override
    public PagoEstatusResponse consultarEstatus(String upc) {
        GestoPagoTransaccion tx = transaccionRepository.findByUpc(upc.trim())
                .orElseThrow(() -> new RecursoNoEncontradoException(CatalogoCodigoError.TRANSACCION_NO_ENCONTRADA,
                        CatalogoCodigoError.TRANSACCION_NO_ENCONTRADA.getDescripcion()));

        EstatusTransaccion estatus = EstatusTransaccion.valueOf(tx.getEstatus());
        boolean definitivo = estatus == EstatusTransaccion.EXITOSA || estatus == EstatusTransaccion.RECHAZADA;
        String mensaje = switch (estatus) {
            case EXITOSA -> "El pago fue aplicado correctamente";
            case RECHAZADA -> "El pago no fue aplicado y el monto fue liberado en su cuenta";
            case PROCESANDO, PENDIENTE_CONCILIACION -> "El resultado esta siendo verificado con el proveedor. No reintente la operacion";
            case REVISION_MANUAL -> "La operacion requiere revision del equipo de soporte. No reintente la operacion";
        };

        return PagoEstatusResponse.builder()
                .upc(tx.getUpc())
                .estatus(tx.getEstatus())
                .definitivo(definitivo)
                .mensaje(mensaje)
                .monto(tx.getMonto())
                .numAutorizacion(estatus == EstatusTransaccion.EXITOSA ? tx.getNumAutorizacion() : null)
                .fechaCreacion(tx.getFechaCreacion())
                .fechaActualizacion(tx.getFechaActualizacion())
                .build();
    }

    // ---------------------------------------------------------------------------------------------
    // Validaciones
    // ---------------------------------------------------------------------------------------------

    private String normalizarIdempotencyKey(String clave) {
        if (clave == null || clave.isBlank()) {
            return null;
        }
        String limpia = clave.trim();
        if (!IDEMPOTENCY_KEY_PATTERN.matcher(limpia).matches()) {
            throw new ReglaNegocioException(CatalogoCodigoError.DATOS_ENTRADA_INVALIDOS,
                    "La cabecera Idempotency-Key debe tener entre 8 y 64 caracteres alfanumericos, guion o guion bajo");
        }
        return limpia;
    }

    private String calcularHuella(String numCuenta, PagoServicioRequest request, String telefono, String referencia, BigDecimal monto) {
        return DatosSensibles.sha256(String.join("|", numCuenta, String.valueOf(request.getIdServicio()),
                String.valueOf(request.getIdProducto()), monto.toPlainString(), telefono, referencia));
    }

    /**
     * De acuerdo con la especificación técnica de PuntoRed (getProductList):
     * - Si tipoFront == 1: el campo "precio" representa el precio final fijo a cobrar (no se permite manipular).
     * - Si tipoFront == 2: el campo "precio" representa la comisión de la transacción y el monto del recibo es abierto
     *   dentro del rango permitido [montoMinimoAbierto, montoMaximoAbierto].
     */
    private void validarMontoContraCatalogo(ProductItemDto producto, BigDecimal monto) {
        BigDecimal precio = producto.getPrecio();
        boolean esPrecioFijo = (producto.getTipoFront() == null || Integer.valueOf(1).equals(producto.getTipoFront()))
                && precio != null && precio.signum() > 0;
        if (esPrecioFijo) {
            if (monto.compareTo(precio.setScale(2, RoundingMode.HALF_UP)) != 0) {
                throw new ReglaNegocioException(CatalogoCodigoError.MONTO_NO_PERMITIDO,
                        "El producto solicitado solo admite el monto de " + precio.setScale(2, RoundingMode.HALF_UP));
            }
            return;
        }
        if (monto.compareTo(montoMinimoAbierto) < 0 || monto.compareTo(montoMaximoAbierto) > 0) {
            throw new ReglaNegocioException(CatalogoCodigoError.MONTO_NO_PERMITIDO,
                    "El monto debe estar entre " + montoMinimoAbierto.setScale(2, RoundingMode.HALF_UP)
                            + " y " + montoMaximoAbierto.setScale(2, RoundingMode.HALF_UP));
        }
    }

    /**
     * Garantiza que el idServicio e idProducto existan en el catálogo de /productos (Redis -> PostgreSQL -> GestoPago fallback).
     */
    private ProductItemDto validarServicioYProductoEnCatalogo(Long idServicio, Long idProducto) {
        ProductCategorizedResponse catalogo = productoService.obtenerProductosCategorizados();
        List<ProductItemDto> listaProductos = null;

        if (catalogo != null && catalogo.getCategorias() != null && !catalogo.getCategorias().isEmpty()) {
            listaProductos = catalogo.getCategorias().values().stream()
                    .flatMap(Collection::stream)
                    .toList();
        } else {
            // En caso de que aún no haya corrido el cron de las 6:00 AM, consultamos el listado directo
            ProductListResponse directo = productoService.obtenerListaProductos();
            if (directo != null && directo.getProductos() != null) {
                listaProductos = directo.getProductos();
            }
        }

        if (listaProductos == null || listaProductos.isEmpty()) {
            throw new RecursoNoEncontradoException(CatalogoCodigoError.CATALOGO_NO_DISPONIBLE,
                    "El catalogo de productos (/productos) no se encuentra disponible para validar el servicio");
        }

        boolean existeServicio = listaProductos.stream()
                .anyMatch(p -> p.getIdServicio() != null && p.getIdServicio().equals(idServicio));

        if (!existeServicio) {
            throw new RecursoNoEncontradoException(CatalogoCodigoError.SERVICIO_NO_EXISTE,
                    "El servicio con idServicio " + idServicio + " no existe en el catalogo de /productos");
        }

        ProductItemDto productoEncontrado = listaProductos.stream()
                .filter(p -> p.getIdServicio() != null && p.getIdServicio().equals(idServicio)
                        && p.getIdProducto() != null && p.getIdProducto().equals(idProducto))
                .findFirst()
                .orElseThrow(() -> new RecursoNoEncontradoException(CatalogoCodigoError.PRODUCTO_NO_EXISTE,
                        "El producto con idProducto " + idProducto + " no existe o no pertenece al servicio con idServicio " + idServicio + " en el catalogo de /productos"));

        if (productoEncontrado.getUrlLogo() == null || productoEncontrado.getUrlLogo().trim().isEmpty()) {
            productoEncontrado.setUrlLogo(logoServicioResolver.resolverUrlLogo(
                    productoEncontrado.getServicio(),
                    productoEncontrado.getProducto(),
                    productoEncontrado.getIdServicio(),
                    productoEncontrado.getIdProducto()
            ));
        }

        return productoEncontrado;
    }

    /**
     * Valida el segundo factor de autenticación (2FA) exclusivamente mediante Google Authenticator
     * (TOTP RFC 6238) configurado por el titular en su perfil.
     */
    private void validarAutenticacion2FA(Cliente cliente, String valor2fa) {
        if (valor2fa == null || valor2fa.trim().isEmpty()) {
            throw new AutenticacionException(CatalogoCodigoError.AUTENTICACION_2FA_FALLIDA,
                    "Ingresa el codigo de 6 digitos de Google Authenticator para autorizar el pago");
        }

        UsuarioLogin usuario = usuarioLoginRepository.findByClienteIdCliente(cliente.getIdCliente())
                .orElseThrow(() -> new AutenticacionException(CatalogoCodigoError.AUTENTICACION_2FA_FALLIDA,
                        "El cliente titular no cuenta con credenciales de seguridad registradas"));

        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException(CatalogoCodigoError.USUARIO_INACTIVO,
                    "El usuario de acceso del cliente se encuentra inactivo");
        }

        if (!Boolean.TRUE.equals(usuario.getTotpHabilitado())
                || usuario.getTotpSecret() == null
                || usuario.getTotpSecret().trim().isEmpty()) {
            throw new AutenticacionException(CatalogoCodigoError.AUTENTICACION_2FA_FALLIDA,
                    "Debes configurar y activar Google Authenticator dentro de Mi Perfil para poder comprar o pagar servicios");
        }

        String codigoLimpio = valor2fa.replaceAll("\\s+", "");
        if (!GoogleAuthenticatorUtil.verificarCodigo(usuario.getTotpSecret(), codigoLimpio)) {
            throw new AutenticacionException(CatalogoCodigoError.AUTENTICACION_2FA_FALLIDA,
                    "Codigo de Google Authenticator invalido o expirado. Ingresa los 6 digitos vigentes de tu aplicacion");
        }

        List<SesionLogin> sesionesActivas = sesionLoginRepository.findByUsuarioIdUsuarioAndActivaTrue(usuario.getIdUsuario());
        LocalDateTime ahora = LocalDateTime.now();
        for (SesionLogin sesion : sesionesActivas) {
            if (!sesion.haExpiradoPorInactividad(MINUTOS_INACTIVIDAD_SESION)) {
                sesion.setUltimoAcceso(ahora);
                sesion.setFechaExpiracion(ahora.plusMinutes(MINUTOS_INACTIVIDAD_SESION));
                sesionLoginRepository.save(sesion);
            }
        }
        log.info("[PagoServicio 2FA]: Validacion exitosa mediante Google Authenticator (TOTP) para clienteId={}", cliente.getIdCliente());
    }

    private String resolverLeyendaComprobante(SendTxXmlResponse xml, ProductItemDto productoCatalogo, boolean exitoso) {
        if (xml != null && xml.getMensaje() != null && xml.getMensaje().getLegend() != null
                && !xml.getMensaje().getLegend().trim().isEmpty()) {
            return xml.getMensaje().getLegend().trim();
        }
        if (productoCatalogo != null && productoCatalogo.getLegend() != null
                && !productoCatalogo.getLegend().trim().isEmpty()) {
            return productoCatalogo.getLegend().trim();
        }
        String servicio = (productoCatalogo != null && productoCatalogo.getServicio() != null && !productoCatalogo.getServicio().isBlank())
                ? productoCatalogo.getServicio().trim()
                : "tu servicio";
        return construirLeyendaPorDefecto(servicio, exitoso);
    }

    private String construirLeyendaPorDefecto(String servicio, boolean exitoso) {
        if (exitoso) {
            return "Gracias por tu pago de " + servicio
                    + ", para cualquier duda o aclaracion con tu operacion por favor llama al 55 5727 0000 y proporciona el Numero de Autorizacion de tu operacion. Conserva tu comprobante de pago.";
        }
        return "Para cualquier duda o aclaracion con esta operacion de " + servicio
                + ", por favor llama al 55 5727 0000 y proporciona el Folio UPC de seguimiento. Conserva este comprobante.";
    }

    private String extraerIdTxXml(SendTxXmlResponse xml) {
        if (xml.getIdTx() != null) {
            return xml.getIdTx();
        }
        if (xml.getMensaje() != null) {
            return xml.getMensaje().getIdTx();
        }
        return null;
    }

    private static String limpiarIdentificadorVisible(String valor) {
        if (valor == null) {
            return null;
        }
        String v = valor.trim();
        if (v.isEmpty() || TELEFONO_DEFECTO_PIN.equals(v) || TELEFONO_DEFECTO_SERVICIOS.equals(v)) {
            return null;
        }
        return v;
    }

    private String resolverEmailDestino(String correoRequest, String correoCliente) {
        if (correoCliente != null && !correoCliente.trim().isEmpty()) {
            return correoCliente.trim();
        }
        if (correoRequest != null && !correoRequest.trim().isEmpty()) {
            return correoRequest.trim();
        }
        return null;
    }

    private BigDecimal parsearDecimalSeguro(String valor) {
        if (valor == null || valor.trim().isEmpty()) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        try {
            return new BigDecimal(valor.trim().replace(",", "")).setScale(2, RoundingMode.HALF_UP);
        } catch (Exception e) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
    }
}
