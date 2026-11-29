package com.proyecto.servicios.model.cliente;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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
public class TotpActivarRequest {

    @NotBlank(message = "El codigo de 6 digitos de Google Authenticator es obligatorio")
    @Pattern(regexp = "^\\d{6}$", message = "El codigo de Google Authenticator debe contener exactamente 6 digitos numericos")
    private String codigoTotp;
}
