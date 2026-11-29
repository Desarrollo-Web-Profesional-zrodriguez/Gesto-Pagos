package com.proyecto.servicios.controller.cliente;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.proyecto.servicios.exception.AutenticacionException;
import com.proyecto.servicios.model.cliente.BiometriaFacialRequest;
import com.proyecto.servicios.model.cliente.LoginRequest;
import com.proyecto.servicios.model.cliente.LoginResponse;
import com.proyecto.servicios.model.cliente.TotpActivarRequest;
import com.proyecto.servicios.model.cliente.TotpConfigResponse;
import com.proyecto.servicios.model.cliente.TotpDesactivarRequest;
import com.proyecto.servicios.model.cliente.TotpGenerarRequest;
import com.proyecto.servicios.service.cliente.AuthService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@Tag(name = "Autenticacion y Biometria", description = "Login seguro (password cifrado + biometria MediaPipe) y control de sesiones con contador de 5 min de inactividad")
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    @Operation(summary = "Iniciar sesion", description = "Autentica mediante contrasena cifrada y/o vector biometrico facial MediaPipe. Inicia contador de 5 minutos de inactividad.")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @GetMapping("/validar-sesion")
    @Operation(summary = "Validar sesion activa", description = "Verifica si el token sigue activo dentro de los 5 minutos de inactividad y renueva el tiempo.")
    public ResponseEntity<Map<String, Object>> validarSesion(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'", example = "Bearer 550e8400-e29b-41d4-a716-446655440000") 
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "Token de sesion directo", example = "550e8400-e29b-41d4-a716-446655440000") 
            @RequestParam(value = "token", required = false) String tokenParam) {

        String tokenLimpio = extraerToken(authHeader, tokenParam);
        return ResponseEntity.ok(authService.validarSesionConDetalle(tokenLimpio));
    }

    @PostMapping("/logout")
    @Operation(summary = "Cerrar sesion", description = "Finaliza la sesion activa del usuario (baja logica de la sesion).")
    public ResponseEntity<Map<String, Object>> logout(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'", example = "Bearer 550e8400-e29b-41d4-a716-446655440000") 
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "Token de sesion directo", example = "550e8400-e29b-41d4-a716-446655440000") 
            @RequestParam(value = "token", required = false) String tokenParam) {

        String tokenLimpio = extraerToken(authHeader, tokenParam);
        authService.logout(tokenLimpio);

        return ResponseEntity.ok(Map.of(
            "mensaje", "Sesion cerrada exitosamente."
        ));
    }

    @PostMapping("/biometria-facial")
    @Operation(summary = "Configurar o desactivar biometria facial", description = "Permite al cliente autenticado registrar, actualizar o eliminar su perfil de reconocimiento facial confirmando su contrasena actual.")
    public ResponseEntity<Map<String, Object>> configurarBiometriaFacial(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody BiometriaFacialRequest request) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.configurarBiometriaFacial(tokenLimpio, request));
    }

    @GetMapping("/biometria-facial/estado")
    @Operation(summary = "Consultar estado de biometria facial", description = "Indica si el titular autenticado cuenta actualmente con reconocimiento facial registrado.")
    public ResponseEntity<Map<String, Object>> consultarEstadoBiometria(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.consultarEstadoBiometria(tokenLimpio));
    }

    @GetMapping("/2fa/totp/estado")
    @Operation(summary = "Consultar estado de Google Authenticator (TOTP)", description = "Indica si el cliente autenticado tiene configurado y activo Google Authenticator para autorizar compras y pagos.")
    public ResponseEntity<TotpConfigResponse> consultarEstadoTotp(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.consultarEstadoTotp(tokenLimpio));
    }

    @PostMapping("/2fa/totp/generar")
    @Operation(summary = "Generar clave secreta y codigo QR de Google Authenticator", description = "Valida la contrasena actual del titular y genera un secreto Base32 + QR otpauth:// listo para escanear en Google Authenticator desde su perfil.")
    public ResponseEntity<TotpConfigResponse> generarTotp(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody TotpGenerarRequest request) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.generarConfiguracionTotp(tokenLimpio, request));
    }

    @PostMapping("/2fa/totp/activar")
    @Operation(summary = "Confirmar y activar Google Authenticator", description = "Verifica el codigo temporal de 6 digitos generado por Google Authenticator y activa el 2FA del perfil para habilitar compras.")
    public ResponseEntity<TotpConfigResponse> activarTotp(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody TotpActivarRequest request) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.activarTotp(tokenLimpio, request));
    }

    @PostMapping("/2fa/totp/desactivar")
    @Operation(summary = "Desactivar Google Authenticator", description = "Permite desactivar o restablecer Google Authenticator desde el perfil confirmando la contrasena actual.")
    public ResponseEntity<TotpConfigResponse> desactivarTotp(
            @Parameter(description = "Token de sesion en formato 'Bearer <token>'")
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody TotpDesactivarRequest request) {
        String tokenLimpio = extraerToken(authHeader, null);
        return ResponseEntity.ok(authService.desactivarTotp(tokenLimpio, request));
    }

    private String extraerToken(String authHeader, String tokenParam) {
        if (authHeader != null && !authHeader.trim().isEmpty() && !authHeader.trim().equalsIgnoreCase("Bearer")) {
            return authHeader.replaceAll("(?i)^bearer\\s*", "").trim();
        }
        if (tokenParam != null && !tokenParam.trim().isEmpty()) {
            return tokenParam.replaceAll("(?i)^bearer\\s*", "").trim();
        }
        throw new AutenticacionException("Debe proporcionar el token de sesion en el encabezado 'Authorization: Bearer <token>' o en el parametro '?token=<token>'");
    }
}
