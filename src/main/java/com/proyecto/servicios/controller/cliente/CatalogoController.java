package com.proyecto.servicios.controller.cliente;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.proyecto.servicios.exception.RecursoNoEncontradoException;
import com.proyecto.servicios.model.cliente.CodigoPostalResponse;
import com.proyecto.servicios.model.cliente.NacionalidadBusquedaRequest;
import com.proyecto.servicios.model.cliente.NacionalidadResponse;
import com.proyecto.servicios.repositorys.cliente.NacionalidadRepository;
import com.proyecto.servicios.service.cliente.CodigoPostalService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;

@RestController
@RequestMapping("/catalogos")
@RequiredArgsConstructor
@Validated
@Tag(name = "Catalogos", description = "Endpoints para consulta de catalogos del sistema almacenados en base de datos")
public class CatalogoController {

    private final NacionalidadRepository nacionalidadRepository;
    private final CodigoPostalService codigoPostalService;

    private static final List<Map<String, String>> CATALOGO_OCUPACIONES = List.of(
            Map.of("nombre", "Empleado Sector Privado", "sector", "Corporativo"),
            Map.of("nombre", "Servidor Público", "sector", "Gobierno"),
            Map.of("nombre", "Comerciante", "sector", "Comercio"),
            Map.of("nombre", "Empresario o Socio", "sector", "Negocios"),
            Map.of("nombre", "Profesionista Independiente", "sector", "Independiente"),
            Map.of("nombre", "Ingeniero de Software", "sector", "Tecnología"),
            Map.of("nombre", "Analista de Sistemas y Datos", "sector", "Tecnología"),
            Map.of("nombre", "Ingeniero Civil o Industrial", "sector", "Ingeniería"),
            Map.of("nombre", "Arquitecto", "sector", "Construcción"),
            Map.of("nombre", "Diseñador", "sector", "Creativo"),
            Map.of("nombre", "Contador Público", "sector", "Finanzas"),
            Map.of("nombre", "Administrador de Empresas", "sector", "Negocios"),
            Map.of("nombre", "Asesor Financiero o Ejecutivo Bancario", "sector", "Finanzas"),
            Map.of("nombre", "Abogado", "sector", "Legal"),
            Map.of("nombre", "Médico", "sector", "Salud"),
            Map.of("nombre", "Enfermero o Personal de Salud", "sector", "Salud"),
            Map.of("nombre", "Docente o Investigador", "sector", "Educación"),
            Map.of("nombre", "Ventas y Atención a Clientes", "sector", "Comercial"),
            Map.of("nombre", "Mercadotecnia y Comunicación", "sector", "Comercial"),
            Map.of("nombre", "Operador de Transporte o Logística", "sector", "Logística"),
            Map.of("nombre", "Técnico Especializado u Oficio", "sector", "Servicios"),
            Map.of("nombre", "Estudiante Universitario", "sector", "Educación"),
            Map.of("nombre", "Hogar", "sector", "Hogar"),
            Map.of("nombre", "Pensionado o Jubilado", "sector", "Retiro"),
            Map.of("nombre", "Otra Actividad Económica", "sector", "General")
    );

    @GetMapping("/ocupaciones")
    @Operation(summary = "Listar catalogo de ocupaciones", description = "Obtiene el catálogo oficial de ocupaciones y profesiones disponibles para el perfil laboral del cliente.")
    public ResponseEntity<List<Map<String, String>>> listarOcupaciones() {
        return ResponseEntity.ok(CATALOGO_OCUPACIONES);
    }

    @GetMapping("/codigos-postales/{cp}")
    @Operation(summary = "Consultar estado, municipio y colonias por código postal", description = "Obtiene el estado, municipio/alcaldía y las colonias oficiales pertenecientes exclusivamente al código postal de 5 dígitos indicado.")
    public ResponseEntity<CodigoPostalResponse> consultarCodigoPostal(
            @Parameter(description = "Código postal mexicano de 5 dígitos", example = "03100")
            @PathVariable("cp") @Pattern(regexp = "^\\d{5}$", message = "El codigo postal debe tener exactamente 5 digitos numericos") String cp) {
        return ResponseEntity.ok(codigoPostalService.consultarPorCodigoPostal(cp));
    }

    @GetMapping("/nacionalidades")
    @Operation(summary = "Listar catalogo de nacionalidades", description = "Obtiene todas las nacionalidades activas registradas en la base de datos.")
    public ResponseEntity<List<NacionalidadResponse>> listarNacionalidades() {
        List<NacionalidadResponse> lista = nacionalidadRepository.findByActivoTrue().stream()
                .map(n -> NacionalidadResponse.builder()
                        .idNacionalidad(n.getIdNacionalidad())
                        .claveIso(n.getClaveIso())
                        .pais(n.getPais())
                        .gentilicio(n.getGentilicio())
                        .build())
                .toList();
        return ResponseEntity.ok(lista);
    }

    @GetMapping("/nacionalidades/{id}")
    @Operation(summary = "Consultar nacionalidad por ID", description = "Obtiene los detalles de una nacionalidad especifica por su ID de catalogo.")
    public ResponseEntity<NacionalidadResponse> obtenerNacionalidadPorId(
            @Parameter(description = "ID de la nacionalidad (mayor a cero)", example = "1") 
            @PathVariable @Positive(message = "El ID de la nacionalidad debe ser un numero mayor a cero") Long id) {
        return nacionalidadRepository.findById(id)
                .map(n -> ResponseEntity.ok(NacionalidadResponse.builder()
                        .idNacionalidad(n.getIdNacionalidad())
                        .claveIso(n.getClaveIso())
                        .pais(n.getPais())
                        .gentilicio(n.getGentilicio())
                        .build()))
                .orElseThrow(() -> new RecursoNoEncontradoException("Nacionalidad no encontrada con ID: " + id));
    }

    @PostMapping("/nacionalidades/buscar")
    @Operation(summary = "Buscar nacionalidad mediante Request DTO", description = "Obtiene los detalles de una nacionalidad por su clave ISO, pais o gentilicio sin usar ID.")
    public ResponseEntity<NacionalidadResponse> buscarNacionalidadPorRequest(
            @Valid @RequestBody NacionalidadBusquedaRequest request) {
        String criterio = request.getCriterio().trim();
        return nacionalidadRepository.findByClaveIsoIgnoreCase(criterio)
                .or(() -> nacionalidadRepository.findByGentilicioIgnoreCase(criterio))
                .or(() -> nacionalidadRepository.findByPaisIgnoreCase(criterio))
                .map(n -> ResponseEntity.ok(NacionalidadResponse.builder()
                        .idNacionalidad(n.getIdNacionalidad())
                        .claveIso(n.getClaveIso())
                        .pais(n.getPais())
                        .gentilicio(n.getGentilicio())
                        .build()))
                .orElseThrow(() -> new RecursoNoEncontradoException("Nacionalidad no encontrada con el criterio: " + criterio));
    }
}
