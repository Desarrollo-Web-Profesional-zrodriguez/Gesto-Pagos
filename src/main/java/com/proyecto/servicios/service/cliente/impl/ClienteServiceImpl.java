package com.proyecto.servicios.service.cliente.impl;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Period;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.proyecto.servicios.entity.cliente.Cliente;
import com.proyecto.servicios.entity.cliente.Cuenta;
import com.proyecto.servicios.entity.cliente.Domicilio;
import com.proyecto.servicios.entity.cliente.Saldo;
import com.proyecto.servicios.entity.cliente.UsuarioLogin;
import com.proyecto.servicios.exception.ClienteNoEncontradoException;
import com.proyecto.servicios.exception.CurpDuplicadaException;
import com.proyecto.servicios.exception.ReglaNegocioException;
import com.proyecto.servicios.exception.RfcDuplicadoException;
import com.proyecto.servicios.model.cliente.ClienteBusquedaAvanzadaRequest;
import com.proyecto.servicios.model.cliente.ClientePatchRequest;
import com.proyecto.servicios.model.cliente.ClienteRegistroRequest;
import com.proyecto.servicios.model.cliente.ClienteResponse;
import com.proyecto.servicios.model.cliente.CuentaResponse;
import com.proyecto.servicios.model.cliente.DomicilioDto;
import com.proyecto.servicios.model.cliente.SaldoResponse;
import com.proyecto.servicios.entity.cliente.Nacionalidad;
import com.proyecto.servicios.repositorys.cliente.ClienteRepository;
import com.proyecto.servicios.repositorys.cliente.CuentaRepository;
import com.proyecto.servicios.repositorys.cliente.DomicilioRepository;
import com.proyecto.servicios.repositorys.cliente.NacionalidadRepository;
import com.proyecto.servicios.repositorys.cliente.SaldoRepository;
import com.proyecto.servicios.repositorys.cliente.UsuarioLoginRepository;
import com.proyecto.servicios.service.cliente.ClienteService;
import com.proyecto.servicios.service.cliente.util.PasswordEncryptionUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClienteServiceImpl implements ClienteService {

    private final ClienteRepository clienteRepository;
    private final DomicilioRepository domicilioRepository;
    private final CuentaRepository cuentaRepository;
    private final SaldoRepository saldoRepository;
    private final UsuarioLoginRepository usuarioLoginRepository;
    private final NacionalidadRepository nacionalidadRepository;

    private static final String ESTATUS_ACTIVA = "ACTIVA";
    private static final String ESTATUS_INACTIVA = "INACTIVA";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Override
    @Transactional
    public ClienteResponse registrarCliente(ClienteRegistroRequest request) {
        log.info("[Onboarding]: Iniciando registro para CURP: {}", request.getCurp());

        // 1. Validar Mayoría de Edad (18+)
        validarMayoriaDeEdad(request.getFechaNacimiento());

        // 2. Validar Unicidad de CURP, RFC y Correo
        validarUnicidad(request.getCurp(), request.getRfc(), request.getCorreoElectronico(), null);

        // 3. Crear y Persistir Cliente
        Nacionalidad nac = resolverNacionalidad(request.getIdNacionalidad(), request.getNacionalidad());
        Double ingreso = (request.getIngresoMensual() != null) ? request.getIngresoMensual().doubleValue() : 0.0;
        Cliente cliente = Cliente.builder()
                .nombre(request.getNombre().trim())
                .segundoNombre(request.getSegundoNombre() != null ? request.getSegundoNombre().trim() : null)
                .apellidoPaterno(request.getApellidoPaterno().trim())
                .apellidoMaterno(request.getApellidoMaterno().trim())
                .fechaNacimiento(request.getFechaNacimiento())
                .curp(request.getCurp().trim().toUpperCase())
                .rfc(request.getRfc().trim().toUpperCase())
                .sexo(request.getSexo().trim().toUpperCase())
                .idNacionalidad(nac.getIdNacionalidad())
                .nacionalidad(nac.getGentilicio())
                .estadoCivil(request.getEstadoCivil().trim())
                .correoElectronico(request.getCorreoElectronico().trim().toLowerCase())
                .telefonoMovil(request.getTelefonoMovil().trim())
                .telefonoAlternativo(request.getTelefonoAlternativo() != null ? request.getTelefonoAlternativo().trim() : null)
                .ocupacion(request.getOcupacion().trim())
                .empresa(request.getEmpresa().trim())
                .ingresoMensual(ingreso)
                .activo(true)
                .build();

        Cliente clienteGuardado = clienteRepository.save(cliente);

        // 4. Crear Domicilio
        DomicilioDto domDto = request.getDomicilio();
        Domicilio domicilio = Domicilio.builder()
                .cliente(clienteGuardado)
                .calle(domDto.getCalle().trim())
                .numeroExterior(domDto.getNumeroExterior().trim())
                .numeroInterior(domDto.getNumeroInterior() != null ? domDto.getNumeroInterior().trim() : null)
                .colonia(domDto.getColonia().trim())
                .municipio(domDto.getMunicipio().trim())
                .estado(domDto.getEstado().trim())
                .codigoPostal(domDto.getCodigoPostal().trim())
                .pais(domDto.getPais().trim())
                .build();
        domicilioRepository.save(domicilio);
        clienteGuardado.getDomicilios().add(domicilio);

        // 5. Creación Automática de Cuenta Bancaria
        String numeroCuenta = generarNumeroCuentaUnico();
        Cuenta cuenta = Cuenta.builder()
                .cliente(clienteGuardado)
                .numeroCuenta(numeroCuenta)
                .tipoCuenta("DEBITO")
                .estatus(ESTATUS_ACTIVA)
                .build();
        Cuenta cuentaGuardada = cuentaRepository.save(cuenta);

        // 6. Asignar Saldo Inicial
        Double saldoInicial = (request.getSaldoInicial() != null && request.getSaldoInicial().doubleValue() >= 0.0) 
                ? request.getSaldoInicial().doubleValue() : 0.0;
        Saldo saldo = Saldo.builder()
                .cuenta(cuentaGuardada)
                .saldoDisponible(saldoInicial)
                .saldoContable(saldoInicial)
                .build();
        saldoRepository.save(saldo);
        cuentaGuardada.setSaldo(saldo);
        clienteGuardado.getCuentas().add(cuentaGuardada);

        // 7. Crear Usuario de Acceso (Password cifrado + Embedding MediaPipe)
        String hashPassword = PasswordEncryptionUtil.cifrarPassword(request.getPassword());
        UsuarioLogin usuario = UsuarioLogin.builder()
                .cliente(clienteGuardado)
                .username(request.getCorreoElectronico().trim().toLowerCase())
                .passwordHash(hashPassword)
                .biometricoFacialEmbedding(request.getBiometricoFacialEmbedding())
                .activo(true)
                .build();
        usuarioLoginRepository.save(usuario);
        clienteGuardado.setUsuarioLogin(usuario);

        log.info("[Onboarding]: Exitoso para cliente, Cuenta asignada: {}", numeroCuenta);
        ClienteResponse response = mapearAClienteResponse(clienteGuardado);
        response.setIdCliente(null);
        if (response.getCuentas() != null) {
            response.getCuentas().forEach(c -> c.setIdCliente(null));
        }
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorIdentificador(String identificador) {
        ClienteResponse resp = mapearAClienteResponse(buscarClienteEntidadPorIdentificador(identificador));
        resp.setIdCliente(null);
        if (resp.getCuentas() != null) {
            resp.getCuentas().forEach(c -> c.setIdCliente(null));
        }
        return resp;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClienteResponse> busquedaAvanzada(ClienteBusquedaAvanzadaRequest request) {
        if (request == null || !tieneCriteriosBusqueda(request)) {
            return obtenerTodos();
        }

        Map<Long, Cliente> clientesMap = new LinkedHashMap<>();
        poblarCandidatosBusqueda(request, clientesMap);

        boolean tieneActivo = request.getActivo() != null;
        boolean tieneFechas = request.getFechaInicio() != null && request.getFechaFin() != null;

        List<Cliente> resultado = clientesMap.values().stream()
                .filter(c -> !tieneActivo || request.getActivo().equals(c.getActivo()))
                .filter(c -> !tieneFechas || (c.getFechaCreacion() != null 
                        && !c.getFechaCreacion().toLocalDate().isBefore(request.getFechaInicio())
                        && !c.getFechaCreacion().toLocalDate().isAfter(request.getFechaFin())))
                .toList();

        if (resultado.isEmpty()) {
            throw new ClienteNoEncontradoException("No se encontro ningun cliente con los criterios proporcionados");
        }

        return resultado.stream().map(c -> {
            ClienteResponse resp = mapearAClienteResponse(c);
            resp.setIdCliente(null);
            if (resp.getCuentas() != null) {
                resp.getCuentas().forEach(cta -> cta.setIdCliente(null));
            }
            return resp;
        }).toList();
    }

    private boolean tieneCriteriosBusqueda(ClienteBusquedaAvanzadaRequest request) {
        return (request.getIdentificador() != null && !request.getIdentificador().trim().isEmpty())
                || (request.getCurp() != null && !request.getCurp().trim().isEmpty())
                || (request.getRfc() != null && !request.getRfc().trim().isEmpty())
                || (request.getCorreoElectronico() != null && !request.getCorreoElectronico().trim().isEmpty())
                || (request.getNumeroCuenta() != null && !request.getNumeroCuenta().trim().isEmpty())
                || request.getActivo() != null
                || (request.getFechaInicio() != null && request.getFechaFin() != null);
    }

    private void poblarCandidatosBusqueda(ClienteBusquedaAvanzadaRequest request, Map<Long, Cliente> clientesMap) {
        if (request.getIdentificador() != null && !request.getIdentificador().trim().isEmpty()) {
            poblarPorIdentificador(request.getIdentificador().trim(), clientesMap);
        }
        if (request.getCurp() != null && !request.getCurp().trim().isEmpty()) {
            clienteRepository.findByCurpContainingIgnoreCase(request.getCurp().trim())
                    .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        }
        if (request.getRfc() != null && !request.getRfc().trim().isEmpty()) {
            clienteRepository.findByRfcContainingIgnoreCase(request.getRfc().trim())
                    .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        }
        if (request.getCorreoElectronico() != null && !request.getCorreoElectronico().trim().isEmpty()) {
            clienteRepository.findByCorreoElectronicoContainingIgnoreCase(request.getCorreoElectronico().trim())
                    .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        }
        if (request.getNumeroCuenta() != null && !request.getNumeroCuenta().trim().isEmpty()) {
            clienteRepository.buscarPorNumeroCuentaContaining(request.getNumeroCuenta().trim())
                    .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        }
        boolean tieneActivo = request.getActivo() != null;
        boolean tieneFechas = request.getFechaInicio() != null && request.getFechaFin() != null;
        if (clientesMap.isEmpty() && (tieneActivo || tieneFechas)) {
            clienteRepository.findAll().forEach(c -> clientesMap.put(c.getIdCliente(), c));
        }
    }

    private void poblarPorIdentificador(String idVal, Map<Long, Cliente> clientesMap) {
        try {
            Cliente c = buscarClienteEntidadPorIdentificador(idVal);
            clientesMap.put(c.getIdCliente(), c);
        } catch (Exception ignored) {
            log.debug("Cliente no encontrado por identificador exacto en busqueda: {}", idVal);
        }
        clienteRepository.findByCurpContainingIgnoreCase(idVal)
                .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        clienteRepository.findByRfcContainingIgnoreCase(idVal)
                .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        clienteRepository.findByCorreoElectronicoContainingIgnoreCase(idVal)
                .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        clienteRepository.buscarPorNumeroCuentaContaining(idVal)
                .forEach(c -> clientesMap.put(c.getIdCliente(), c));
        clienteRepository.buscarPorNombreOCoincidencia(idVal)
                .forEach(c -> clientesMap.put(c.getIdCliente(), c));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClienteResponse> obtenerTodos() {
        return clienteRepository.findAll().stream()
                .map(this::mapearAClienteResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorId(Long id) {
        Cliente cliente = clienteRepository.findById(id)
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro ningun cliente con el ID: " + id));
        return mapearAClienteResponse(cliente);
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorCurp(String curp) {
        Cliente cliente = clienteRepository.findByCurp(curp.trim().toUpperCase())
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro cliente con la CURP: " + curp));
        return mapearAClienteResponse(cliente);
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorRfc(String rfc) {
        Cliente cliente = clienteRepository.findByRfc(rfc.trim().toUpperCase())
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro cliente con el RFC: " + rfc));
        return mapearAClienteResponse(cliente);
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorCorreo(String correo) {
        Cliente cliente = clienteRepository.findByCorreoElectronico(correo.trim().toLowerCase())
                .orElseThrow(() -> new ClienteNoEncontradoException("El correo electronico no existe: " + correo));
        return mapearAClienteResponse(cliente);
    }

    @Override
    @Transactional(readOnly = true)
    public ClienteResponse obtenerPorNumeroCuenta(String numeroCuenta) {
        Cliente cliente = clienteRepository.findByCuentasNumeroCuenta(numeroCuenta.trim())
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro cliente asociado a la cuenta: " + numeroCuenta));
        return mapearAClienteResponse(cliente);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClienteResponse> obtenerClientesActivos() {
        return clienteRepository.findByActivoTrue().stream()
                .map(this::mapearAClienteResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClienteResponse> obtenerPorRangoFechas(LocalDate inicio, LocalDate fin) {
        if (inicio == null || fin == null) {
            throw new ReglaNegocioException("Las fechas de inicio y fin son obligatorias");
        }
        if (inicio.isAfter(fin)) {
            throw new ReglaNegocioException("La fecha inicial ('" + inicio + "') no puede ser posterior a la fecha final ('" + fin + "')");
        }
        LocalDateTime desde = inicio.atStartOfDay();
        LocalDateTime hasta = fin.atTime(LocalTime.MAX);
        return clienteRepository.findByFechaCreacionBetween(desde, hasta).stream()
                .map(this::mapearAClienteResponse)
                .toList();
    }

    @Override
    @Transactional
    public ClienteResponse actualizarCompleto(Long id, ClienteRegistroRequest request) {
        Cliente cliente = clienteRepository.findById(id)
                .orElseThrow(() -> new ClienteNoEncontradoException("Cliente no encontrado con ID: " + id));

        // Regla: CURP y RFC no se pueden modificar
        if (!cliente.getCurp().equalsIgnoreCase(request.getCurp().trim())) {
            throw new ReglaNegocioException("No esta permitido modificar la CURP del cliente");
        }
        if (!cliente.getRfc().equalsIgnoreCase(request.getRfc().trim())) {
            throw new ReglaNegocioException("No esta permitido modificar el RFC del cliente");
        }

        // Validar unicidad de correo si cambió y sincronizar usuario de acceso
        String nuevoCorreo = request.getCorreoElectronico().trim().toLowerCase();
        if (!cliente.getCorreoElectronico().equalsIgnoreCase(nuevoCorreo)) {
            validarUnicidad(null, null, nuevoCorreo, id);
            cliente.setCorreoElectronico(nuevoCorreo);
            sincronizarUsernameUsuarioLogin(id, nuevoCorreo);
        } else {
            sincronizarUsernameUsuarioLogin(id, cliente.getCorreoElectronico().trim().toLowerCase());
        }

        if (request.getPassword() != null && !request.getPassword().trim().isEmpty()) {
            usuarioLoginRepository.findByClienteIdCliente(id).ifPresent(u -> {
                u.setPasswordHash(PasswordEncryptionUtil.cifrarPassword(request.getPassword()));
                usuarioLoginRepository.save(u);
            });
        }

        validarMayoriaDeEdad(request.getFechaNacimiento());

        cliente.setNombre(request.getNombre().trim());
        cliente.setSegundoNombre(request.getSegundoNombre() != null ? request.getSegundoNombre().trim() : null);
        cliente.setApellidoPaterno(request.getApellidoPaterno().trim());
        cliente.setApellidoMaterno(request.getApellidoMaterno().trim());
        cliente.setFechaNacimiento(request.getFechaNacimiento());
        cliente.setSexo(request.getSexo().trim().toUpperCase());
        Nacionalidad nacActualizada = resolverNacionalidad(request.getIdNacionalidad(), request.getNacionalidad());
        cliente.setIdNacionalidad(nacActualizada.getIdNacionalidad());
        cliente.setNacionalidad(nacActualizada.getGentilicio());
        cliente.setEstadoCivil(request.getEstadoCivil().trim());
        cliente.setTelefonoMovil(request.getTelefonoMovil().trim());
        cliente.setTelefonoAlternativo(request.getTelefonoAlternativo() != null ? request.getTelefonoAlternativo().trim() : null);
        cliente.setOcupacion(request.getOcupacion().trim());
        cliente.setEmpresa(request.getEmpresa().trim());
        cliente.setIngresoMensual(request.getIngresoMensual().doubleValue());

        // Actualizar Domicilio
        if (request.getDomicilio() != null && !cliente.getDomicilios().isEmpty()) {
            Domicilio dom = cliente.getDomicilios().get(0);
            DomicilioDto dDto = request.getDomicilio();
            dom.setCalle(dDto.getCalle().trim());
            dom.setNumeroExterior(dDto.getNumeroExterior().trim());
            dom.setNumeroInterior(dDto.getNumeroInterior() != null ? dDto.getNumeroInterior().trim() : null);
            dom.setColonia(dDto.getColonia().trim());
            dom.setMunicipio(dDto.getMunicipio().trim());
            dom.setEstado(dDto.getEstado().trim());
            dom.setCodigoPostal(dDto.getCodigoPostal().trim());
            dom.setPais(dDto.getPais().trim());
        }

        return mapearAClienteResponse(clienteRepository.save(cliente));
    }

    @Override
    @Transactional
    public ClienteResponse actualizarParcial(Long id, ClientePatchRequest request) {
        Cliente cliente = clienteRepository.findById(id)
                .orElseThrow(() -> new ClienteNoEncontradoException("Cliente no encontrado con ID: " + id));

        actualizarNombresPatch(cliente, request);
        actualizarIdentidadPatch(cliente, request);
        actualizarContactoYEmpleoPatch(cliente, request, id);
        actualizarEstatusYCuentasPatch(cliente, request.getActivo());
        actualizarDomicilioPatch(cliente, request.getDomicilio());

        return mapearAClienteResponse(clienteRepository.save(cliente));
    }

    private void actualizarNombresPatch(Cliente cliente, ClientePatchRequest request) {
        if (request.getNombre() != null) cliente.setNombre(request.getNombre().trim());
        if (request.getSegundoNombre() != null) {
            String seg = request.getSegundoNombre().trim();
            cliente.setSegundoNombre(seg.isEmpty() ? null : seg);
        }
        if (request.getApellidoPaterno() != null) cliente.setApellidoPaterno(request.getApellidoPaterno().trim());
        if (request.getApellidoMaterno() != null) cliente.setApellidoMaterno(request.getApellidoMaterno().trim());
    }

    private void actualizarIdentidadPatch(Cliente cliente, ClientePatchRequest request) {
        if (request.getFechaNacimiento() != null) {
            validarMayoriaDeEdad(request.getFechaNacimiento());
            cliente.setFechaNacimiento(request.getFechaNacimiento());
        }
        if (request.getSexo() != null) cliente.setSexo(request.getSexo().trim().toUpperCase());
        if (request.getIdNacionalidad() != null || (request.getNacionalidad() != null && !request.getNacionalidad().trim().isEmpty())) {
            Nacionalidad nacPatch = resolverNacionalidad(request.getIdNacionalidad(), request.getNacionalidad());
            cliente.setIdNacionalidad(nacPatch.getIdNacionalidad());
            cliente.setNacionalidad(nacPatch.getGentilicio());
        }
        if (request.getEstadoCivil() != null) cliente.setEstadoCivil(request.getEstadoCivil().trim());
    }

    private void actualizarContactoYEmpleoPatch(Cliente cliente, ClientePatchRequest request, Long id) {
        if (request.getCorreoElectronico() != null && !request.getCorreoElectronico().trim().isEmpty()) {
            String nuevoCorreo = request.getCorreoElectronico().trim().toLowerCase();
            if (!nuevoCorreo.equalsIgnoreCase(cliente.getCorreoElectronico())) {
                validarUnicidad(null, null, nuevoCorreo, id);
                cliente.setCorreoElectronico(nuevoCorreo);
            }
            sincronizarUsernameUsuarioLogin(id, nuevoCorreo);
        }
        if (request.getTelefonoMovil() != null) cliente.setTelefonoMovil(request.getTelefonoMovil().trim());
        if (request.getTelefonoAlternativo() != null) cliente.setTelefonoAlternativo(request.getTelefonoAlternativo().trim());
        if (request.getOcupacion() != null) cliente.setOcupacion(request.getOcupacion().trim());
        if (request.getEmpresa() != null) cliente.setEmpresa(request.getEmpresa().trim());
        if (request.getIngresoMensual() != null) cliente.setIngresoMensual(request.getIngresoMensual().doubleValue());
    }

    private void actualizarEstatusYCuentasPatch(Cliente cliente, Boolean activo) {
        if (activo != null) {
            cliente.setActivo(activo);
            if (cliente.getCuentas() != null) {
                String estatus = Boolean.FALSE.equals(activo) ? ESTATUS_INACTIVA : ESTATUS_ACTIVA;
                cliente.getCuentas().forEach(c -> c.setEstatus(estatus));
            }
        }
    }

    private void actualizarDomicilioPatch(Cliente cliente, DomicilioDto dDto) {
        if (dDto == null || cliente.getDomicilios().isEmpty()) {
            return;
        }
        Domicilio dom = cliente.getDomicilios().get(0);
        actualizarCallesDomicilio(dom, dDto);
        actualizarUbicacionDomicilio(dom, dDto);
    }

    private void actualizarCallesDomicilio(Domicilio dom, DomicilioDto dDto) {
        if (dDto.getCalle() != null) dom.setCalle(dDto.getCalle().trim());
        if (dDto.getNumeroExterior() != null) dom.setNumeroExterior(dDto.getNumeroExterior().trim());
        if (dDto.getNumeroInterior() != null) dom.setNumeroInterior(dDto.getNumeroInterior().trim());
        if (dDto.getColonia() != null) dom.setColonia(dDto.getColonia().trim());
    }

    private void actualizarUbicacionDomicilio(Domicilio dom, DomicilioDto dDto) {
        if (dDto.getMunicipio() != null) dom.setMunicipio(dDto.getMunicipio().trim());
        if (dDto.getEstado() != null) dom.setEstado(dDto.getEstado().trim());
        if (dDto.getCodigoPostal() != null) dom.setCodigoPostal(dDto.getCodigoPostal().trim());
        if (dDto.getPais() != null) dom.setPais(dDto.getPais().trim());
    }

    @Override
    @Transactional
    public void desactivarCliente(Long id) {
        Cliente cliente = clienteRepository.findById(id)
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro el cliente con ID: " + id));

        // Baja lógica
        cliente.setActivo(false);
        // Regla: Solo clientes activos pueden tener cuentas activas
        cliente.getCuentas().forEach(cuenta -> cuenta.setEstatus(ESTATUS_INACTIVA));
        clienteRepository.save(cliente);
        log.info("[BajaLogica]: Cliente con ID {} y sus cuentas han sido desactivados", id);
    }

    @Override
    @Transactional
    public ClienteResponse reactivarCliente(Long id) {
        Cliente cliente = clienteRepository.findById(id)
                .orElseThrow(() -> new ClienteNoEncontradoException("No se encontro el cliente con ID: " + id));

        cliente.setActivo(true);
        cliente.getCuentas().forEach(cuenta -> cuenta.setEstatus(ESTATUS_ACTIVA));
        return mapearAClienteResponse(clienteRepository.save(cliente));
    }

    @Override
    @Transactional
    public ClienteResponse actualizarCompleto(ClienteRegistroRequest request) {
        if (request == null) {
            throw new ReglaNegocioException("Los datos para actualizar el cliente son requeridos");
        }
        String idTarget = resolverIdentificadorObjetivo(request);
        if (idTarget == null || idTarget.trim().isEmpty()) {
            throw new ReglaNegocioException("Debe proporcionar un identificador, CURP o RFC en la solicitud para actualizar el cliente");
        }
        return actualizarCompletoPorIdentificador(idTarget, request);
    }

    private String resolverIdentificadorObjetivo(ClienteRegistroRequest request) {
        if (request.getIdentificador() != null && !request.getIdentificador().trim().isEmpty()) {
            return request.getIdentificador().trim();
        }
        if (request.getCurp() != null && !request.getCurp().trim().isEmpty()) {
            return request.getCurp().trim();
        }
        return request.getRfc();
    }

    @Override
    @Transactional
    public ClienteResponse actualizarCompletoPorIdentificador(String identificador, ClienteRegistroRequest request) {
        Cliente cliente = buscarClienteEntidadPorIdentificador(identificador);
        return actualizarCompleto(cliente.getIdCliente(), request);
    }

    @Override
    @Transactional
    public ClienteResponse actualizarParcial(ClientePatchRequest request) {
        if (request == null) {
            throw new ReglaNegocioException("Los datos para actualizacion parcial son requeridos");
        }
        String idTarget = resolverIdentificadorPatch(request);
        if (idTarget == null || idTarget.trim().isEmpty()) {
            throw new ReglaNegocioException("Debe proporcionar el identificador del cliente en el cuerpo de la peticion ('identificador' o 'correoElectronico')");
        }
        return actualizarParcialPorIdentificador(idTarget, request);
    }

    private String resolverIdentificadorPatch(ClientePatchRequest request) {
        if (request.getIdentificador() != null && !request.getIdentificador().trim().isEmpty()) {
            return request.getIdentificador().trim();
        }
        if (request.getCorreoElectronico() != null && !request.getCorreoElectronico().trim().isEmpty()) {
            return request.getCorreoElectronico().trim();
        }
        return null;
    }

    @Override
    @Transactional
    public ClienteResponse actualizarParcialPorIdentificador(String identificador, ClientePatchRequest request) {
        Cliente cliente = buscarClienteEntidadPorIdentificador(identificador);
        return actualizarParcial(cliente.getIdCliente(), request);
    }

    @Override
    @Transactional
    public ClienteResponse desactivarClientePorIdentificador(String identificador) {
        Cliente cliente = buscarClienteEntidadPorIdentificador(identificador);
        desactivarCliente(cliente.getIdCliente());
        Cliente desactivado = clienteRepository.findById(cliente.getIdCliente()).orElse(cliente);
        ClienteResponse resp = mapearAClienteResponse(desactivado);
        resp.setIdCliente(null);
        if (resp.getCuentas() != null) {
            resp.getCuentas().forEach(c -> c.setIdCliente(null));
        }
        return resp;
    }

    @Override
    @Transactional
    public ClienteResponse reactivarClientePorIdentificador(String identificador) {
        Cliente cliente = buscarClienteEntidadPorIdentificador(identificador);
        ClienteResponse resp = reactivarCliente(cliente.getIdCliente());
        resp.setIdCliente(null);
        if (resp.getCuentas() != null) {
            resp.getCuentas().forEach(c -> c.setIdCliente(null));
        }
        return resp;
    }

    private Cliente buscarClienteEntidadPorIdentificador(String criterio) {
        if (criterio == null || criterio.trim().isEmpty()) {
            throw new ReglaNegocioException("Debe proporcionar un identificador valido (RFC, CURP, correo electronico o numero de cuenta)");
        }
        String valor = criterio.trim();

        // 1. Intentar por CURP (exactamente 18 caracteres)
        Optional<Cliente> opt = clienteRepository.findByCurpIgnoreCase(valor);
        if (opt.isPresent()) return opt.get();

        // 2. Intentar por RFC (12 o 13 caracteres)
        opt = clienteRepository.findByRfcIgnoreCase(valor);
        if (opt.isPresent()) return opt.get();

        // 3. Intentar por correo si contiene '@'
        if (valor.contains("@")) {
            opt = clienteRepository.findByCorreoElectronicoIgnoreCase(valor);
            if (opt.isPresent()) return opt.get();
        }

        // 4. Intentar por numero de cuenta
        opt = clienteRepository.findByCuentasNumeroCuenta(valor);
        if (opt.isPresent()) return opt.get();

        // 5. Fallback por correo electronico sin '@'
        opt = clienteRepository.findByCorreoElectronicoIgnoreCase(valor);
        if (opt.isPresent()) return opt.get();

        // 5.1 Fallback por username en usuarios_login (por si el correo del cliente fue editado antes)
        Optional<UsuarioLogin> optLogin = usuarioLoginRepository.findByUsernameIgnoreCase(valor);
        if (optLogin.isPresent() && optLogin.get().getCliente() != null) {
            Cliente cliVinculado = optLogin.get().getCliente();
            if (cliVinculado.getCorreoElectronico() != null && !cliVinculado.getCorreoElectronico().isBlank()
                    && !cliVinculado.getCorreoElectronico().equalsIgnoreCase(optLogin.get().getUsername())) {
                sincronizarUsernameUsuarioLogin(cliVinculado.getIdCliente(), cliVinculado.getCorreoElectronico().trim().toLowerCase());
            }
            return cliVinculado;
        }

        // 6. Intentar por coincidencia de nombre o apellidos
        List<Cliente> porNombre = clienteRepository.buscarPorNombreOCoincidencia(valor);
        if (!porNombre.isEmpty()) {
            return porNombre.get(0);
        }

        throw new ClienteNoEncontradoException("No se encontro cliente con el identificador proporcionado: " + valor);
    }

    // --- Métodos Auxiliares y Validaciones ---

    private void validarMayoriaDeEdad(LocalDate fechaNacimiento) {
        if (fechaNacimiento == null) {
            throw new ReglaNegocioException("La fecha de nacimiento es obligatoria");
        }
        int edad = Period.between(fechaNacimiento, LocalDate.now()).getYears();
        if (edad < 18) {
            throw new ReglaNegocioException("El cliente debe ser mayor de edad (18 anos o mas). Edad actual calculada: " + edad);
        }
    }

    private void validarUnicidad(String curp, String rfc, String correo, Long idActual) {
        if (curp != null && clienteRepository.existsByCurp(curp.trim().toUpperCase())) {
            throw new CurpDuplicadaException(curp);
        }
        if (rfc != null && clienteRepository.existsByRfc(rfc.trim().toUpperCase())) {
            throw new RfcDuplicadoException(rfc);
        }
        if (correo != null) {
            String correoNorm = correo.trim().toLowerCase();
            clienteRepository.findByCorreoElectronico(correoNorm).ifPresent(c -> {
                if (idActual == null || !c.getIdCliente().equals(idActual)) {
                    throw new ReglaNegocioException("Ya existe un cliente registrado con el correo: " + correo);
                }
            });
            usuarioLoginRepository.findByUsernameIgnoreCase(correoNorm).ifPresent(u -> {
                Long ownerId = u.getCliente() != null ? u.getCliente().getIdCliente() : null;
                if (idActual == null || !idActual.equals(ownerId)) {
                    throw new ReglaNegocioException("Ya existe un usuario registrado con el correo: " + correo);
                }
            });
        }
    }

    private void sincronizarUsernameUsuarioLogin(Long idCliente, String nuevoCorreo) {
        if (idCliente == null || nuevoCorreo == null || nuevoCorreo.isBlank()) {
            return;
        }
        usuarioLoginRepository.findByClienteIdCliente(idCliente).ifPresent(usuario -> {
            if (!nuevoCorreo.equalsIgnoreCase(usuario.getUsername())) {
                usuario.setUsername(nuevoCorreo);
                usuarioLoginRepository.save(usuario);
                log.info("[ClienteService]: Sincronizado username de acceso al nuevo correo del cliente ID={}", idCliente);
            }
        });
    }

    private String generarNumeroCuentaUnico() {
        String numCuenta;
        do {
            // Genera número de 16 dígitos numéricos (ej. 1000000000000000 a 9999999999999999)
            StringBuilder sb = new StringBuilder(16);
            sb.append(1 + RANDOM.nextInt(9)); // Primer dígito entre 1 y 9
            for (int i = 1; i < 16; i++) {
                sb.append(RANDOM.nextInt(10));
            }
            numCuenta = sb.toString();
        } while (cuentaRepository.existsByNumeroCuenta(numCuenta));
        return numCuenta;
    }

    private ClienteResponse mapearAClienteResponse(Cliente c) {
        String nombreCompleto = c.getNombre() 
                + (c.getSegundoNombre() != null ? " " + c.getSegundoNombre() : "")
                + " " + c.getApellidoPaterno() + " " + c.getApellidoMaterno();

        int edad = (c.getFechaNacimiento() != null) ? Period.between(c.getFechaNacimiento(), LocalDate.now()).getYears() : 0;

        List<DomicilioDto> domDtos = c.getDomicilios().stream().map(d -> DomicilioDto.builder()
                .calle(d.getCalle())
                .numeroExterior(d.getNumeroExterior())
                .numeroInterior(d.getNumeroInterior())
                .colonia(d.getColonia())
                .municipio(d.getMunicipio())
                .estado(d.getEstado())
                .codigoPostal(d.getCodigoPostal())
                .pais(d.getPais())
                .build()).toList();

        List<CuentaResponse> cuentaResponses = c.getCuentas().stream().map(cta -> {
            SaldoResponse sResp = null;
            if (cta.getSaldo() != null) {
                sResp = SaldoResponse.builder()
                        .idSaldo(cta.getSaldo().getIdSaldo())
                        .numeroCuenta(cta.getNumeroCuenta())
                        .saldoDisponible(cta.getSaldo().getSaldoDisponible())
                        .saldoContable(cta.getSaldo().getSaldoContable())
                        .fechaUltimaActualizacion(cta.getSaldo().getFechaUltimaActualizacion())
                        .build();
            }
            return CuentaResponse.builder()
                    .idCuenta(cta.getIdCuenta())
                    .idCliente(c.getIdCliente())
                    .nombreTitular(nombreCompleto)
                    .numeroCuenta(cta.getNumeroCuenta())
                    .tipoCuenta(cta.getTipoCuenta())
                    .estatus(cta.getEstatus())
                    .fechaApertura(cta.getFechaApertura())
                    .saldo(sResp)
                    .build();
        }).toList();

        Optional<UsuarioLogin> usuarioOpt = c.getIdCliente() != null
                ? usuarioLoginRepository.findByClienteIdCliente(c.getIdCliente())
                : Optional.empty();
        boolean biometriaFacialActiva = usuarioOpt
                .map(u -> u.getBiometricoFacialEmbedding() != null
                        && !u.getBiometricoFacialEmbedding().trim().isEmpty())
                .orElse(false);
        boolean totpActivo = usuarioOpt
                .map(u -> Boolean.TRUE.equals(u.getTotpHabilitado())
                        && u.getTotpSecret() != null
                        && !u.getTotpSecret().trim().isEmpty())
                .orElse(false);

        return ClienteResponse.builder()
                .idCliente(c.getIdCliente())
                .nombre(c.getNombre())
                .segundoNombre(c.getSegundoNombre())
                .apellidoPaterno(c.getApellidoPaterno())
                .apellidoMaterno(c.getApellidoMaterno())
                .nombreCompleto(nombreCompleto)
                .fechaNacimiento(c.getFechaNacimiento())
                .edad(edad)
                .curp(c.getCurp())
                .rfc(c.getRfc())
                .sexo(c.getSexo())
                .idNacionalidad(c.getIdNacionalidad())
                .nacionalidad(c.getNacionalidad())
                .estadoCivil(c.getEstadoCivil())
                .correoElectronico(c.getCorreoElectronico())
                .telefonoMovil(c.getTelefonoMovil())
                .telefonoAlternativo(c.getTelefonoAlternativo())
                .ocupacion(c.getOcupacion())
                .empresa(c.getEmpresa())
                .ingresoMensual(c.getIngresoMensual())
                .activo(c.getActivo())
                .biometriaFacialActiva(biometriaFacialActiva)
                .totpActivo(totpActivo)
                .fechaCreacion(c.getFechaCreacion())
                .fechaModificacion(c.getFechaModificacion())
                .domicilios(domDtos)
                .cuentas(cuentaResponses)
                .build();
    }

    private Nacionalidad resolverNacionalidad(Long idNacionalidad, String nombreNacionalidad) {
        if (idNacionalidad != null) {
            return nacionalidadRepository.findById(idNacionalidad)
                    .orElseThrow(() -> new ReglaNegocioException("La nacionalidad con ID " + idNacionalidad + " no existe en el catalogo de la base de datos"));
        }
        if (nombreNacionalidad != null && !nombreNacionalidad.trim().isEmpty()) {
            String nombreLimpio = nombreNacionalidad.trim();
            if (nombreLimpio.matches("^\\d+$")) {
                Long id = Long.parseLong(nombreLimpio);
                return nacionalidadRepository.findById(id)
                        .orElseThrow(() -> new ReglaNegocioException("La nacionalidad con ID " + id + " no existe en el catalogo de la base de datos"));
            }
            return nacionalidadRepository.findByGentilicioIgnoreCase(nombreLimpio)
                    .or(() -> nacionalidadRepository.findByPaisIgnoreCase(nombreLimpio))
                    .or(() -> nacionalidadRepository.findByClaveIsoIgnoreCase(nombreLimpio))
                    .orElseThrow(() -> new ReglaNegocioException("La nacionalidad '" + nombreLimpio + "' no existe en el catalogo de la base de datos"));
        }
        throw new ReglaNegocioException("La nacionalidad es obligatoria. Debe proporcionar idNacionalidad o nombre de la nacionalidad del catalogo");
    }
}
