package com.proyecto.servicios.service.cliente.impl;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.proyecto.servicios.entity.cliente.SesionLogin;
import com.proyecto.servicios.entity.cliente.UsuarioLogin;
import com.proyecto.servicios.exception.AutenticacionException;
import com.proyecto.servicios.exception.ReglaNegocioException;
import com.proyecto.servicios.model.cliente.BiometriaFacialRequest;
import com.proyecto.servicios.model.cliente.LoginRequest;
import com.proyecto.servicios.model.cliente.LoginResponse;
import com.proyecto.servicios.model.cliente.TotpActivarRequest;
import com.proyecto.servicios.model.cliente.TotpConfigResponse;
import com.proyecto.servicios.model.cliente.TotpDesactivarRequest;
import com.proyecto.servicios.model.cliente.TotpGenerarRequest;
import com.proyecto.servicios.repositorys.cliente.SesionLoginRepository;
import com.proyecto.servicios.repositorys.cliente.UsuarioLoginRepository;
import com.proyecto.servicios.service.cliente.AuthService;
import com.proyecto.servicios.service.cliente.util.BiometriaFacialUtil;
import com.proyecto.servicios.service.cliente.util.GoogleAuthenticatorUtil;
import com.proyecto.servicios.service.cliente.util.PasswordEncryptionUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final int MINUTOS_INACTIVIDAD = 5;

    private final UsuarioLoginRepository usuarioLoginRepository;
    private final SesionLoginRepository sesionLoginRepository;

    @Override
    @Transactional
    public LoginResponse login(LoginRequest request) {
        log.info("[Auth]: Intento de login para usuario: {}", request.getUsername());

        String correoEntrada = request.getUsername().trim().toLowerCase();
        UsuarioLogin usuario = usuarioLoginRepository.findByUsername(correoEntrada)
                .or(() -> usuarioLoginRepository.findByUsernameIgnoreCase(correoEntrada))
                .or(() -> usuarioLoginRepository.findByClienteCorreoElectronicoIgnoreCase(correoEntrada))
                .orElseThrow(() -> new AutenticacionException("El correo electronico no existe"));

        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException("El usuario se encuentra inactivo");
        }

        // Si un administrador actualizó el correo del cliente, sincronizamos automáticamente el username de acceso
        if (usuario.getCliente() != null
                && usuario.getCliente().getCorreoElectronico() != null
                && !usuario.getCliente().getCorreoElectronico().trim().isEmpty()) {
            String correoClienteActual = usuario.getCliente().getCorreoElectronico().trim().toLowerCase();
            if (!correoClienteActual.equalsIgnoreCase(usuario.getUsername())) {
                usuario.setUsername(correoClienteActual);
                usuarioLoginRepository.save(usuario);
                log.info("[Auth]: Sincronizado username de login con el correo actual del cliente ID={}",
                        usuario.getCliente().getIdCliente());
            }
        }

        boolean autenticado = verificarPassword(request.getPassword(), usuario);
        if (!autenticado) {
            autenticado = verificarBiometriaFacial(request.getBiometricoFacialEmbedding(), usuario);
        }

        if (!autenticado) {
            throw new AutenticacionException("Debe proporcionar contrasena o vector biometrico facial");
        }

        inactivarSesionesPrevias(usuario.getIdUsuario());

        // Crear nueva sesión con timeout de 5 minutos de inactividad
        LocalDateTime ahora = LocalDateTime.now();
        String tokenSesion = UUID.randomUUID().toString();

        SesionLogin nuevaSesion = SesionLogin.builder()
                .usuario(usuario)
                .tokenSesion(tokenSesion)
                .activa(true)
                .ultimoAcceso(ahora)
                .fechaInicio(ahora)
                .fechaExpiracion(ahora.plusMinutes(MINUTOS_INACTIVIDAD))
                .build();

        sesionLoginRepository.save(nuevaSesion);

        return LoginResponse.builder()
                .tokenSesion(tokenSesion)
                .activa(true)
                .tipoToken("Bearer")
                .fechaInicio(ahora)
                .fechaExpiracion(ahora.plusMinutes(MINUTOS_INACTIVIDAD))
                .minutosInactividadMaximos(MINUTOS_INACTIVIDAD)
                .idUsuario(usuario.getIdUsuario())
                .idCliente(usuario.getCliente() != null ? usuario.getCliente().getIdCliente() : null)
                .username(usuario.getUsername())
                .nombreCliente(resolverNombreCliente(usuario))
                .biometriaFacialActiva(tieneBiometriaRegistrada(usuario))
                .totpActivo(tieneTotpActivo(usuario))
                .mensaje("Inicio de sesion exitoso. Inactividad maxima permitida: 5 minutos.")
                .build();
    }

    private boolean verificarPassword(String password, UsuarioLogin usuario) {
        if (password == null || password.trim().isEmpty()) {
            return false;
        }
        if (PasswordEncryptionUtil.verificarPassword(password, usuario.getPasswordHash())) {
            log.info("[Auth]: Autenticacion exitosa por contrasena para: {}", usuario.getUsername());
            return true;
        }
        log.warn("[Auth]: Contrasena distinta a la registrada para: {}", usuario.getUsername());
        throw new AutenticacionException("La contrasena es distinta a la registrada");
    }

    private boolean verificarBiometriaFacial(String embedding, UsuarioLogin usuario) {
        if (embedding == null || embedding.trim().isEmpty()) {
            return false;
        }
        if (usuario.getBiometricoFacialEmbedding() == null) {
            throw new AutenticacionException("El usuario no tiene registrado perfil biometrico facial");
        }
        boolean coincidencia = BiometriaFacialUtil.coincideEmbedding(
                usuario.getBiometricoFacialEmbedding(), 
                embedding
        );
        if (coincidencia) {
            log.info("[Auth]: Autenticacion exitosa por biometria facial MediaPipe para: {}", usuario.getUsername());
            return true;
        }
        log.warn("[Auth]: Fallo la verificacion de embedding biometrico facial para: {}", usuario.getUsername());
        throw new AutenticacionException("El vector biometrico facial es distinto al registrado");
    }

    private void inactivarSesionesPrevias(Long idUsuario) {
        List<SesionLogin> sesionesPrevias = sesionLoginRepository.findByUsuarioIdUsuarioAndActivaTrue(idUsuario);
        for (SesionLogin sesionPrevia : sesionesPrevias) {
            sesionPrevia.setActiva(false);
        }
        sesionLoginRepository.saveAll(sesionesPrevias);
    }

    private String resolverNombreCliente(UsuarioLogin usuario) {
        return (usuario.getCliente() != null) 
                ? usuario.getCliente().getNombre() + " " + usuario.getCliente().getApellidoPaterno() 
                : usuario.getUsername();
    }

    @Override
    @Transactional
    public boolean validarSesion(String tokenSesion) {
        obtenerSesionActivaRenovada(tokenSesion);
        return true;
    }

    @Override
    @Transactional
    public Map<String, Object> validarSesionConDetalle(String tokenSesion) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        String usernameActual = "";
        String curp = "";
        if (usuario != null) {
            if (usuario.getCliente() != null
                    && usuario.getCliente().getCorreoElectronico() != null
                    && !usuario.getCliente().getCorreoElectronico().isBlank()) {
                usernameActual = usuario.getCliente().getCorreoElectronico().trim().toLowerCase();
                if (!usernameActual.equalsIgnoreCase(usuario.getUsername())) {
                    usuario.setUsername(usernameActual);
                    usuarioLoginRepository.save(usuario);
                }
            } else if (usuario.getUsername() != null) {
                usernameActual = usuario.getUsername().trim().toLowerCase();
            }
            if (usuario.getCliente() != null && usuario.getCliente().getCurp() != null) {
                curp = usuario.getCliente().getCurp().trim();
            }
        }
        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("valida", true);
        detalle.put("username", usernameActual);
        detalle.put("curp", curp);
        detalle.put("biometriaFacialActiva", tieneBiometriaRegistrada(usuario));
        detalle.put("totpActivo", tieneTotpActivo(usuario));
        detalle.put("mensaje", "Sesion valida y activa. Inactividad reseteada a 5 minutos.");
        return detalle;
    }

    @Override
    @Transactional
    public Map<String, Object> configurarBiometriaFacial(String tokenSesion, BiometriaFacialRequest request) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        if (usuario == null || !Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException("El usuario se encuentra inactivo");
        }

        if (request == null || request.getPasswordActual() == null || request.getPasswordActual().trim().isEmpty()) {
            throw new AutenticacionException("Ingresa tu contrasena actual para confirmar la operacion");
        }

        if (!PasswordEncryptionUtil.verificarPassword(request.getPasswordActual(), usuario.getPasswordHash())) {
            throw new AutenticacionException("La contrasena actual ingresada es incorrecta");
        }

        if (Boolean.TRUE.equals(request.getEliminar())) {
            usuario.setBiometricoFacialEmbedding(null);
            usuarioLoginRepository.save(usuario);
            log.info("[Auth]: Reconocimiento facial desactivado para usuario: {}", usuario.getUsername());
            Map<String, Object> respEliminar = new LinkedHashMap<>();
            respEliminar.put("biometriaFacialActiva", false);
            respEliminar.put("mensaje", "Reconocimiento facial desactivado en tu cuenta.");
            return respEliminar;
        }

        String embedding = request.getBiometricoFacialEmbedding();
        if (!BiometriaFacialUtil.esEmbeddingValido(embedding)) {
            throw new ReglaNegocioException(
                    "El registro facial capturado no es valido. Centra tu rostro con buena iluminacion e intenta de nuevo.");
        }

        usuario.setBiometricoFacialEmbedding(embedding.trim());
        usuarioLoginRepository.save(usuario);
        log.info("[Auth]: Reconocimiento facial configurado exitosamente para usuario: {}", usuario.getUsername());
        Map<String, Object> respActivar = new LinkedHashMap<>();
        respActivar.put("biometriaFacialActiva", true);
        respActivar.put("mensaje", "Reconocimiento facial activado correctamente en tu cuenta.");
        return respActivar;
    }

    @Override
    @Transactional
    public Map<String, Object> consultarEstadoBiometria(String tokenSesion) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        boolean activa = tieneBiometriaRegistrada(usuario);
        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put("biometriaFacialActiva", activa);
        estado.put("username", usuario != null && usuario.getUsername() != null ? usuario.getUsername() : "");
        estado.put("mensaje", activa
                ? "Reconocimiento facial activo en tu cuenta."
                : "Reconocimiento facial no configurado en tu cuenta.");
        return estado;
    }

    private SesionLogin obtenerSesionActivaRenovada(String tokenSesion) {
        if (tokenSesion == null || tokenSesion.trim().isEmpty()) {
            throw new AutenticacionException("Token de sesion no proporcionado");
        }

        SesionLogin sesion = sesionLoginRepository.findByTokenSesion(tokenSesion.trim())
                .orElseThrow(() -> new AutenticacionException("Sesion no encontrada"));

        if (!Boolean.TRUE.equals(sesion.getActiva())) {
            throw new AutenticacionException("La sesion se encuentra inactiva o fue cerrada");
        }

        // Validar si superó los 5 minutos de inactividad
        if (sesion.haExpiradoPorInactividad(MINUTOS_INACTIVIDAD)) {
            sesion.setActiva(false);
            sesionLoginRepository.save(sesion);
            log.warn("[Auth]: Sesion {} cerrada automaticamente por 5 minutos de inactividad", tokenSesion);
            throw new AutenticacionException("La sesion ha expirado por inactividad (limite de 5 minutos excedido)");
        }

        // Renovar último acceso y extender la expiración otros 5 minutos
        LocalDateTime ahora = LocalDateTime.now();
        sesion.setUltimoAcceso(ahora);
        sesion.setFechaExpiracion(ahora.plusMinutes(MINUTOS_INACTIVIDAD));
        sesionLoginRepository.save(sesion);
        return sesion;
    }

    private boolean tieneBiometriaRegistrada(UsuarioLogin usuario) {
        return usuario != null
                && usuario.getBiometricoFacialEmbedding() != null
                && !usuario.getBiometricoFacialEmbedding().trim().isEmpty();
    }

    private boolean tieneTotpActivo(UsuarioLogin usuario) {
        return usuario != null
                && Boolean.TRUE.equals(usuario.getTotpHabilitado())
                && usuario.getTotpSecret() != null
                && !usuario.getTotpSecret().trim().isEmpty();
    }

    @Override
    @Transactional
    public TotpConfigResponse consultarEstadoTotp(String tokenSesion) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        boolean activo = tieneTotpActivo(usuario);
        return TotpConfigResponse.builder()
                .totpActivo(activo)
                .issuer(GoogleAuthenticatorUtil.DEFAULT_ISSUER)
                .cuenta(usuario != null ? usuario.getUsername() : "")
                .fechaActivacion(activo ? usuario.getTotpFechaActivacion() : null)
                .mensaje(activo
                        ? "Google Authenticator activo y listo para autorizar tus compras y pagos."
                        : "Google Authenticator no esta configurado. Activalo en tu perfil para poder realizar compras.")
                .build();
    }

    @Override
    @Transactional
    public TotpConfigResponse generarConfiguracionTotp(String tokenSesion, TotpGenerarRequest request) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        if (usuario == null || !Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException("El usuario se encuentra inactivo");
        }
        if (request == null || request.getPasswordActual() == null || request.getPasswordActual().trim().isEmpty()) {
            throw new AutenticacionException("Ingresa tu contrasena actual para configurar Google Authenticator");
        }
        if (!PasswordEncryptionUtil.verificarPassword(request.getPasswordActual(), usuario.getPasswordHash())) {
            throw new AutenticacionException("La contrasena actual ingresada es incorrecta");
        }

        String nuevoSecreto = GoogleAuthenticatorUtil.generarSecretoBase32();
        String cuenta = (usuario.getCliente() != null && usuario.getCliente().getCorreoElectronico() != null)
                ? usuario.getCliente().getCorreoElectronico().trim()
                : usuario.getUsername();
        String otpauthUri = GoogleAuthenticatorUtil.construirOtpAuthUri(
                GoogleAuthenticatorUtil.DEFAULT_ISSUER, cuenta, nuevoSecreto);
        String qrDataUri = GoogleAuthenticatorUtil.generarQrDataUri(otpauthUri);

        usuario.setTotpPendingSecret(nuevoSecreto);
        usuarioLoginRepository.save(usuario);
        log.info("[Auth TOTP]: Secreto pendiente de Google Authenticator generado para usuario: {}", usuario.getUsername());

        return TotpConfigResponse.builder()
                .totpActivo(tieneTotpActivo(usuario))
                .issuer(GoogleAuthenticatorUtil.DEFAULT_ISSUER)
                .cuenta(cuenta)
                .secret(nuevoSecreto)
                .secretFormateado(GoogleAuthenticatorUtil.formatearSecretoManual(nuevoSecreto))
                .otpauthUri(otpauthUri)
                .qrDataUri(qrDataUri)
                .mensaje("Escanea el codigo QR con Google Authenticator e ingresa el codigo de 6 digitos para confirmar.")
                .build();
    }

    @Override
    @Transactional
    public TotpConfigResponse activarTotp(String tokenSesion, TotpActivarRequest request) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        if (usuario == null || !Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException("El usuario se encuentra inactivo");
        }
        if (usuario.getTotpPendingSecret() == null || usuario.getTotpPendingSecret().trim().isEmpty()) {
            throw new ReglaNegocioException(
                    "Primero genera el codigo QR de Google Authenticator antes de confirmar la activacion.");
        }
        String codigo = request != null && request.getCodigoTotp() != null
                ? request.getCodigoTotp().replaceAll("\\s+", "")
                : "";
        if (!GoogleAuthenticatorUtil.verificarCodigo(usuario.getTotpPendingSecret(), codigo)) {
            throw new AutenticacionException(
                    "El codigo de 6 digitos no coincide o ha expirado. Verifica la hora de tu dispositivo e intenta con el codigo actual de Google Authenticator.");
        }

        LocalDateTime ahora = LocalDateTime.now();
        usuario.setTotpSecret(usuario.getTotpPendingSecret().trim());
        usuario.setTotpPendingSecret(null);
        usuario.setTotpHabilitado(true);
        usuario.setTotpFechaActivacion(ahora);
        usuarioLoginRepository.save(usuario);
        log.info("[Auth TOTP]: Google Authenticator activado exitosamente para usuario: {}", usuario.getUsername());

        return TotpConfigResponse.builder()
                .totpActivo(true)
                .issuer(GoogleAuthenticatorUtil.DEFAULT_ISSUER)
                .cuenta(usuario.getUsername())
                .fechaActivacion(ahora)
                .mensaje("Google Authenticator activado correctamente en tu perfil. Ya puedes realizar compras y pagos.")
                .build();
    }

    @Override
    @Transactional
    public TotpConfigResponse desactivarTotp(String tokenSesion, TotpDesactivarRequest request) {
        SesionLogin sesion = obtenerSesionActivaRenovada(tokenSesion);
        UsuarioLogin usuario = sesion.getUsuario();
        if (usuario == null || !Boolean.TRUE.equals(usuario.getActivo())) {
            throw new AutenticacionException("El usuario se encuentra inactivo");
        }
        if (request == null || request.getPasswordActual() == null || request.getPasswordActual().trim().isEmpty()) {
            throw new AutenticacionException("Ingresa tu contrasena actual para desactivar Google Authenticator");
        }
        if (!PasswordEncryptionUtil.verificarPassword(request.getPasswordActual(), usuario.getPasswordHash())) {
            throw new AutenticacionException("La contrasena actual ingresada es incorrecta");
        }
        if (tieneTotpActivo(usuario) && request.getCodigoTotp() != null && !request.getCodigoTotp().trim().isEmpty()) {
            if (!GoogleAuthenticatorUtil.verificarCodigo(usuario.getTotpSecret(), request.getCodigoTotp())) {
                throw new AutenticacionException("El codigo de Google Authenticator ingresado es incorrecto");
            }
        }

        usuario.setTotpSecret(null);
        usuario.setTotpPendingSecret(null);
        usuario.setTotpHabilitado(false);
        usuario.setTotpFechaActivacion(null);
        usuarioLoginRepository.save(usuario);
        log.info("[Auth TOTP]: Google Authenticator desactivado para usuario: {}", usuario.getUsername());

        return TotpConfigResponse.builder()
                .totpActivo(false)
                .issuer(GoogleAuthenticatorUtil.DEFAULT_ISSUER)
                .cuenta(usuario.getUsername())
                .mensaje("Google Authenticator fue desactivado. Recuerda volver a configurarlo en tu perfil cuando desees comprar.")
                .build();
    }

    @Override
    @Transactional
    public void logout(String tokenSesion) {
        sesionLoginRepository.findByTokenSesion(tokenSesion.trim()).ifPresent(sesion -> {
            sesion.setActiva(false);
            sesionLoginRepository.save(sesion);
            log.info("[Auth]: Sesion {} finalizada voluntariamente", tokenSesion);
        });
    }
}
