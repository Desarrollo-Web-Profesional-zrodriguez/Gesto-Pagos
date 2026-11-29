package com.proyecto.servicios.model.cliente;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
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
@Schema(description = "Información geográfica oficial asociada a un código postal mexicano")
public class CodigoPostalResponse {

    @Schema(description = "Código postal de 5 dígitos", example = "03100")
    private String codigoPostal;

    @Schema(description = "Entidad federativa correspondiente al código postal", example = "Ciudad de México")
    private String estado;

    @Schema(description = "Municipio o alcaldía correspondiente al código postal", example = "Benito Juárez")
    private String municipio;

    @Schema(description = "País asociado", example = "México")
    private String pais;

    @Schema(description = "Listado de colonias o asentamientos pertenecientes exclusivamente a este código postal")
    private List<String> colonias;
}
