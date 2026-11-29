package com.proyecto.servicios.model.cliente;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;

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
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TotpConfigResponse {

    private Boolean totpActivo;
    private String issuer;
    private String cuenta;
    private String secret;
    private String secretFormateado;
    private String otpauthUri;
    private String qrDataUri;
    private LocalDateTime fechaActivacion;
    private String mensaje;
}
