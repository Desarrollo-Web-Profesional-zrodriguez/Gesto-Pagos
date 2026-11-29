package com.proyecto.servicios.model.cliente;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TotpDesactivarRequest {

    @NotBlank(message = "Ingresa tu contrasena actual para desactivar Google Authenticator")
    private String passwordActual;

    private String codigoTotp;
}
