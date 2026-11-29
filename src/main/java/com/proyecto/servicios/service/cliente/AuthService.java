package com.proyecto.servicios.service.cliente;

import java.util.Map;

import com.proyecto.servicios.model.cliente.BiometriaFacialRequest;
import com.proyecto.servicios.model.cliente.LoginRequest;
import com.proyecto.servicios.model.cliente.LoginResponse;
import com.proyecto.servicios.model.cliente.TotpActivarRequest;
import com.proyecto.servicios.model.cliente.TotpConfigResponse;
import com.proyecto.servicios.model.cliente.TotpDesactivarRequest;
import com.proyecto.servicios.model.cliente.TotpGenerarRequest;

public interface AuthService {

    // Login por Password y/o Biometría MediaPipe
    LoginResponse login(LoginRequest request);

    // Validación de sesión activa y verificación de los 5 minutos de inactividad
    boolean validarSesion(String tokenSesion);

    // Validación de sesión activa devolviendo identificadores sincronizados del titular
    Map<String, Object> validarSesionConDetalle(String tokenSesion);

    // Cierre de sesión (baja lógica de la sesión)
    void logout(String tokenSesion);

    // Registrar, actualizar o desactivar biometría facial desde el perfil autenticado
    Map<String, Object> configurarBiometriaFacial(String tokenSesion, BiometriaFacialRequest request);

    // Consultar si el usuario autenticado cuenta con biometría facial registrada
    Map<String, Object> consultarEstadoBiometria(String tokenSesion);

    // Consultar estado actual de Google Authenticator (TOTP 2FA)
    TotpConfigResponse consultarEstadoTotp(String tokenSesion);

    // Generar nueva clave secreta y código QR para vincular Google Authenticator
    TotpConfigResponse generarConfiguracionTotp(String tokenSesion, TotpGenerarRequest request);

    // Confirmar y activar Google Authenticator validando el código de 6 dígitos
    TotpConfigResponse activarTotp(String tokenSesion, TotpActivarRequest request);

    // Desactivar Google Authenticator desde el perfil confirmando contraseña actual
    TotpConfigResponse desactivarTotp(String tokenSesion, TotpDesactivarRequest request);
}
