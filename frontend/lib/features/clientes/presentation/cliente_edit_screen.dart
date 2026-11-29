import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gestopago_app/app/theme/app_theme.dart';
import 'package:gestopago_app/core/constants/money_catalogs.dart';
import 'package:gestopago_app/core/network/strict_decimal_json.dart';
import 'package:gestopago_app/core/validation/backend_validators.dart';
import 'package:gestopago_app/core/widgets/app_feedback.dart';
import 'package:gestopago_app/core/widgets/modern_selectors.dart';
import 'package:gestopago_app/features/catalogos_sistema/data/codigo_postal_repository.dart';
import 'package:gestopago_app/features/catalogos_sistema/data/nacionalidad_repository.dart';
import 'package:gestopago_app/features/clientes/data/cliente_models.dart';
import 'package:gestopago_app/features/clientes/data/cliente_repository.dart';

class ClienteEditScreen extends ConsumerStatefulWidget {
  const ClienteEditScreen({
    super.key,
    required this.cliente,
    this.fullUpdateMode = false,
    this.allowFullReplace = false,
  });

  final ClienteDto cliente;
  final bool fullUpdateMode;
  final bool allowFullReplace;

  @override
  ConsumerState<ClienteEditScreen> createState() => _ClienteEditScreenState();
}

class _ClienteEditScreenState extends ConsumerState<ClienteEditScreen> {
  final _formKey = GlobalKey<FormState>();
  late bool _fullReplaceMode = widget.allowFullReplace && widget.fullUpdateMode;
  bool _saving = false;
  bool _obscurePassword = true;
  Object? _error;
  String? _validationSummary;

  late final TextEditingController _nombreCtrl;
  late final TextEditingController _segundoNombreCtrl;
  late final TextEditingController _paternoCtrl;
  late final TextEditingController _maternoCtrl;
  late String _fechaNacimiento;
  late String _sexo;
  late String _estadoCivil;
  NacionalidadDto? _nacionalidadSeleccionada;

  late final TextEditingController _curpCtrl;
  late final TextEditingController _rfcCtrl;
  late final TextEditingController _correoCtrl;
  late final TextEditingController _telMovilCtrl;
  late final TextEditingController _telAltCtrl;
  late String? _ocupacionSeleccionada;
  late final TextEditingController _empresaCtrl;
  late String _ingresoMensual;

  late final TextEditingController _calleCtrl;
  late final TextEditingController _numExtCtrl;
  late final TextEditingController _numIntCtrl;
  late String? _coloniaSeleccionada;
  List<String> _coloniasCp = const [];
  bool _loadingCp = false;
  late final TextEditingController _municipioCtrl;
  late final TextEditingController _estadoCtrl;
  late final TextEditingController _cpCtrl;
  late final TextEditingController _paisCtrl;
  final _passwordCtrl = TextEditingController();

  static const _sexoOptions = <SelectOption<String>>[
    SelectOption(value: 'Masculino', label: 'Masculino'),
    SelectOption(value: 'Femenino', label: 'Femenino'),
  ];

  static const _estadoCivilOptions = <SelectOption<String>>[
    SelectOption(value: 'Soltero', label: 'Soltero(a)'),
    SelectOption(value: 'Casado', label: 'Casado(a)'),
    SelectOption(value: 'Unión libre', label: 'Unión libre'),
    SelectOption(value: 'Viudo', label: 'Viudo(a)'),
  ];

  static String _normalizeSexo(String raw) {
    final norm = raw.trim().toLowerCase();
    if (norm == 'femenino' || norm == 'm' && raw.length == 1) {
      return norm == 'femenino' ? 'Femenino' : 'Masculino';
    }
    return 'Masculino';
  }

  static String _normalizeEstadoCivil(String raw) {
    final norm = raw.trim().toLowerCase();
    if (norm == 'casado') return 'Casado';
    if (norm == 'union libre' || norm == 'unión libre') return 'Unión libre';
    if (norm == 'viudo') return 'Viudo';
    return 'Soltero';
  }

  @override
  void initState() {
    super.initState();
    final c = widget.cliente;
    final dom = c.domicilios.isNotEmpty ? c.domicilios.first : null;
    _nombreCtrl = TextEditingController(text: c.nombre);
    _segundoNombreCtrl = TextEditingController(text: c.segundoNombre ?? '');
    _paternoCtrl = TextEditingController(text: c.apellidoPaterno);
    _maternoCtrl = TextEditingController(text: c.apellidoMaterno);
    _fechaNacimiento =
        c.fechaNacimiento.isNotEmpty ? c.fechaNacimiento : '1995-05-20';
    _sexo = _normalizeSexo(c.sexo);
    _estadoCivil = _normalizeEstadoCivil(c.estadoCivil);

    _curpCtrl = TextEditingController(text: c.curp);
    _rfcCtrl = TextEditingController(text: c.rfc);
    _correoCtrl = TextEditingController(text: c.correoElectronico);
    _telMovilCtrl = TextEditingController(text: c.telefonoMovil);
    _telAltCtrl = TextEditingController(text: c.telefonoAlternativo ?? '');
    final ocuIni = c.ocupacion.trim();
    _ocupacionSeleccionada = ocuIni.isNotEmpty ? ocuIni : null;
    _empresaCtrl = TextEditingController(text: c.empresa);
    _ingresoMensual = StrictDecimal.fromDouble(
      c.ingresoMensual > 0 ? c.ingresoMensual : 10000.0,
    ).toStrictLiteral();

    _calleCtrl = TextEditingController(text: dom?.calle ?? '');
    _numExtCtrl = TextEditingController(text: dom?.numeroExterior ?? '');
    _numIntCtrl = TextEditingController(text: dom?.numeroInterior ?? '');
    final colIni = (dom?.colonia ?? '').trim();
    _coloniaSeleccionada = colIni.isNotEmpty ? colIni : null;
    _municipioCtrl = TextEditingController(text: dom?.municipio ?? '');
    _estadoCtrl = TextEditingController(text: dom?.estado ?? '');
    _cpCtrl = TextEditingController(text: (dom?.codigoPostal ?? '').trim());
    _paisCtrl = TextEditingController(
      text: (dom?.pais ?? '').trim().isNotEmpty ? dom!.pais : 'México',
    );

    if (RegExp(r'^\d{5}$').hasMatch(_cpCtrl.text)) {
      Future.microtask(() => _cargarColoniasCp(_cpCtrl.text));
    }
  }

  Future<void> _cargarColoniasCp(String cp) async {
    setState(() => _loadingCp = true);
    try {
      final info =
          await ref.read(codigoPostalRepositoryProvider).consultarPorCp(cp);
      if (!mounted) return;
      setState(() {
        _coloniasCp = info.colonias;
        if (_estadoCtrl.text.trim().isEmpty && info.estado.isNotEmpty) {
          _estadoCtrl.text = info.estado;
        }
        if (_municipioCtrl.text.trim().isEmpty && info.municipio.isNotEmpty) {
          _municipioCtrl.text = info.municipio;
        }
        if (_coloniaSeleccionada != null &&
            !info.colonias.contains(_coloniaSeleccionada)) {
          final match = info.colonias.where(
            (c) =>
                c.toLowerCase() == _coloniaSeleccionada!.trim().toLowerCase(),
          );
          if (match.isNotEmpty) {
            _coloniaSeleccionada = match.first;
          }
        }
      });
    } catch (_) {
      // Conserva la colonia registrada del cliente si no hay red
    } finally {
      if (mounted) setState(() => _loadingCp = false);
    }
  }

  @override
  void dispose() {
    for (final c in [
      _nombreCtrl,
      _segundoNombreCtrl,
      _paternoCtrl,
      _maternoCtrl,
      _curpCtrl,
      _rfcCtrl,
      _correoCtrl,
      _telMovilCtrl,
      _telAltCtrl,
      _empresaCtrl,
      _calleCtrl,
      _numExtCtrl,
      _numIntCtrl,
      _municipioCtrl,
      _estadoCtrl,
      _cpCtrl,
      _paisCtrl,
      _passwordCtrl,
    ]) {
      c.dispose();
    }
    super.dispose();
  }

  Future<void> _save() async {
    setState(() {
      _error = null;
      _validationSummary = null;
    });

    if (!(_formKey.currentState?.validate() ?? false)) {
      setState(() {
        _validationSummary =
            'Revisa los campos marcados en rojo antes de guardar los cambios.';
      });
      return;
    }

    setState(() => _saving = true);

    try {
      final dom = DomicilioDto(
        calle: _calleCtrl.text,
        numeroExterior: _numExtCtrl.text,
        numeroInterior: _numIntCtrl.text,
        colonia: _coloniaSeleccionada ?? '',
        municipio: _municipioCtrl.text,
        estado: _estadoCtrl.text,
        codigoPostal: _cpCtrl.text,
        pais: _paisCtrl.text,
      );

      final idNac = _nacionalidadSeleccionada?.idNacionalidad ??
          widget.cliente.idNacionalidad;
      final nacNombre =
          _nacionalidadSeleccionada?.gentilicio ?? widget.cliente.nacionalidad;

      final repo = ref.read(clienteRepositoryProvider);
      final ClienteDto updated;
      if (_fullReplaceMode) {
        updated = await repo.actualizarCompleto(
          ClienteRegistroRequestDto(
            identificador: widget.cliente.curp,
            nombre: _nombreCtrl.text,
            segundoNombre: _segundoNombreCtrl.text,
            apellidoPaterno: _paternoCtrl.text,
            apellidoMaterno: _maternoCtrl.text,
            fechaNacimiento: _fechaNacimiento,
            curp: _curpCtrl.text,
            rfc: _rfcCtrl.text,
            sexo: _sexo,
            idNacionalidad: idNac,
            nacionalidad: nacNombre,
            estadoCivil: _estadoCivil,
            correoElectronico: _correoCtrl.text,
            telefonoMovil: _telMovilCtrl.text,
            telefonoAlternativo: _telAltCtrl.text,
            domicilio: dom,
            ocupacion: _ocupacionSeleccionada ?? '',
            empresa: _empresaCtrl.text,
            ingresoMensual: StrictDecimal.parse(_ingresoMensual),
            saldoInicial: StrictDecimal.parse('0.00'),
            password: _passwordCtrl.text,
          ),
        );
      } else {
        updated = await repo.actualizarParcial(
          ClientePatchRequestDto(
            identificador: widget.cliente.curp,
            nombre: _nombreCtrl.text,
            segundoNombre: _segundoNombreCtrl.text,
            apellidoPaterno: _paternoCtrl.text,
            apellidoMaterno: _maternoCtrl.text,
            fechaNacimiento: _fechaNacimiento,
            sexo: _sexo,
            idNacionalidad: idNac,
            nacionalidad: nacNombre,
            estadoCivil: _estadoCivil,
            correoElectronico: _correoCtrl.text,
            telefonoMovil: _telMovilCtrl.text,
            telefonoAlternativo: _telAltCtrl.text,
            domicilio: dom,
            ocupacion: _ocupacionSeleccionada ?? '',
            empresa: _empresaCtrl.text,
            ingresoMensual: StrictDecimal.parse(_ingresoMensual),
          ),
        );
      }
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          behavior: SnackBarBehavior.floating,
          content: Text('Expediente actualizado correctamente.'),
        ),
      );
      Navigator.of(context).pop(updated);
    } catch (e) {
      if (mounted) setState(() => _error = e);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  List<SelectOption<String>> _buildColoniaOptions() {
    final cp = _cpCtrl.text.trim();
    if (_coloniasCp.isNotEmpty) {
      final list = _coloniasCp
          .map(
            (c) => SelectOption<String>(
              value: c,
              label: c,
              badge: cp.isNotEmpty ? 'C.P. $cp' : null,
            ),
          )
          .toList();
      if (_coloniaSeleccionada != null &&
          _coloniaSeleccionada!.isNotEmpty &&
          !_coloniasCp.contains(_coloniaSeleccionada)) {
        list.insert(
          0,
          SelectOption<String>(
            value: _coloniaSeleccionada!,
            label: _coloniaSeleccionada!,
            badge: 'Actual',
          ),
        );
      }
      return list;
    }
    if (_coloniaSeleccionada != null && _coloniaSeleccionada!.isNotEmpty) {
      return [
        SelectOption<String>(
          value: _coloniaSeleccionada!,
          label: _coloniaSeleccionada!,
          badge: 'Actual',
        ),
      ];
    }
    return const [];
  }

  @override
  Widget build(BuildContext context) {
    final nacionalidadesAsync = ref.watch(nacionalidadesCatalogProvider);
    final ocupacionOptions = buildOcupacionSelectOptions(
      currentValue: _ocupacionSeleccionada,
    );
    final ingresoOptions = buildMoneySelectOptions(
      kIngresoMensualPresets,
      currentValue: _ingresoMensual,
    );
    final coloniaOptions = _buildColoniaOptions();

    return Scaffold(
      appBar: AppBar(
        backgroundColor: AppColors.slate950,
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Editar Expediente',
              style: TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800),
            ),
            Text(
              widget.cliente.nombreCompleto,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 11.5, color: Color(0xFF94A3B8)),
            ),
          ],
        ),
      ),
      body: Form(
        key: _formKey,
        autovalidateMode: AutovalidateMode.onUserInteraction,
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            if (widget.allowFullReplace) ...[
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      SegmentedButton<bool>(
                        segments: const [
                          ButtonSegment(
                            value: false,
                            label: Text('Actualización de Datos'),
                            icon: Icon(Icons.edit_note_outlined, size: 18),
                          ),
                          ButtonSegment(
                            value: true,
                            label: Text('Reemplazo Integral'),
                            icon: Icon(Icons.sync_alt, size: 18),
                          ),
                        ],
                        selected: {_fullReplaceMode},
                        onSelectionChanged: (val) {
                          setState(() {
                            _fullReplaceMode = val.first;
                            _validationSummary = null;
                          });
                        },
                      ),
                      const SizedBox(height: 10),
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: _fullReplaceMode
                              ? AppColors.amberSoft
                              : AppColors.skySoft,
                          borderRadius: BorderRadius.circular(10),
                        ),
                        child: Text(
                          _fullReplaceMode
                              ? 'Actualiza el expediente completo incluyendo verificación fiscal y nueva contraseña.'
                              : 'Modifica tus datos con validación en vivo. El código postal y estado permanecen protegidos; selecciona tu colonia dentro del C.P. registrado.',
                          style: TextStyle(
                            fontSize: 12,
                            color: _fullReplaceMode
                                ? const Color(0xFF78350F)
                                : AppColors.sky950,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 12),
            ],
            if (_error != null) ...[
              ErrorBanner(
                error: _error!,
                onDismiss: () => setState(() => _error = null),
              ),
              const SizedBox(height: 12),
            ],
            if (_validationSummary != null) ...[
              ValidationSummary(
                message: _validationSummary,
                onDismiss: () => setState(() => _validationSummary = null),
              ),
              const SizedBox(height: 12),
            ],

            // Sección 1: Información Personal
            _EditSectionCard(
              icon: Icons.person_outline,
              title: 'Información Personal',
              children: [
                if (!_fullReplaceMode) ...[
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AppColors.background,
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: AppColors.border),
                    ),
                    child: Text(
                      'CURP: ${widget.cliente.curp} • RFC: ${widget.cliente.rfc} (protegidos contra edición)',
                      style: const TextStyle(
                        fontSize: 12,
                        color: AppColors.mutedText,
                        fontFamily: 'monospace',
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                ],
                TextFormField(
                  controller: _nombreCtrl,
                  decoration: const InputDecoration(
                    labelText: 'Primer nombre (mín. 3 caracteres) *',
                  ),
                  validator: (v) =>
                      BackendValidators.soloLetrasRequerido(v, 'El nombre'),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _segundoNombreCtrl,
                  maxLength: 120,
                  decoration: const InputDecoration(
                    labelText: 'Segundo(s) nombre(s) (opcional)',
                    hintText: 'Ej. Carlos Alberto',
                    counterText: '',
                  ),
                  validator: (v) => BackendValidators.soloLetrasOpcional(
                    v,
                    'El segundo nombre',
                    max: 120,
                  ),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _paternoCtrl,
                  decoration: const InputDecoration(
                    labelText: 'Apellido paterno (mín. 3 caracteres) *',
                  ),
                  validator: (v) => BackendValidators.soloLetrasRequerido(
                    v,
                    'El apellido paterno',
                  ),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _maternoCtrl,
                  decoration: const InputDecoration(
                    labelText: 'Apellido materno (mín. 3 caracteres) *',
                  ),
                  validator: (v) => BackendValidators.soloLetrasRequerido(
                    v,
                    'El apellido materno',
                  ),
                ),
                const SizedBox(height: 14),
                BirthDateSelector(
                  value: _fechaNacimiento,
                  onChanged: (next) => setState(() => _fechaNacimiento = next),
                ),
                const SizedBox(height: 14),
                Row(
                  children: [
                    Expanded(
                      child: ModernSelectField<String>(
                        label: 'Sexo *',
                        value: _sexo,
                        options: _sexoOptions,
                        onChanged: (v) => setState(() => _sexo = v),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: ModernSelectField<String>(
                        label: 'Estado civil *',
                        value: _estadoCivil,
                        options: _estadoCivilOptions,
                        onChanged: (v) => setState(() => _estadoCivil = v),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                nacionalidadesAsync.when(
                  data: (items) {
                    if (_nacionalidadSeleccionada == null && items.isNotEmpty) {
                      final byId = items.where(
                        (n) => n.idNacionalidad == widget.cliente.idNacionalidad,
                      );
                      if (byId.isNotEmpty) {
                        _nacionalidadSeleccionada = byId.first;
                      } else if (widget.cliente.nacionalidad != null) {
                        final target =
                            widget.cliente.nacionalidad!.trim().toLowerCase();
                        final byName = items.where(
                          (n) =>
                              n.gentilicio.toLowerCase() == target ||
                              n.pais.toLowerCase() == target,
                        );
                        if (byName.isNotEmpty) {
                          _nacionalidadSeleccionada = byName.first;
                        }
                      }
                    }
                    final options = items
                        .map(
                          (n) => SelectOption<NacionalidadDto>(
                            value: n,
                            label: n.gentilicio,
                            badge: '${n.pais} · ${n.claveIso}',
                            searchTerms: '${n.pais} ${n.claveIso}',
                          ),
                        )
                        .toList();
                    return ModernSelectField<NacionalidadDto>(
                      label: 'Nacionalidad',
                      sheetTitle: 'Selecciona una nacionalidad',
                      placeholder: widget.cliente.nacionalidad ??
                          'Seleccionar nacionalidad',
                      leadingIcon: Icons.public_outlined,
                      searchable: true,
                      searchHint: 'Buscar país, nacionalidad o código...',
                      value: _nacionalidadSeleccionada,
                      options: options,
                      onChanged: (v) =>
                          setState(() => _nacionalidadSeleccionada = v),
                    );
                  },
                  loading: () => const LinearProgressIndicator(),
                  error: (_, _) => const SizedBox.shrink(),
                ),
              ],
            ),
            const SizedBox(height: 12),

            // Sección 2: Datos de Contacto
            _EditSectionCard(
              icon: Icons.phone_outlined,
              title: 'Datos de Contacto',
              children: [
                TextFormField(
                  controller: _correoCtrl,
                  keyboardType: TextInputType.emailAddress,
                  decoration: const InputDecoration(
                    labelText: 'Correo electrónico *',
                    prefixIcon: Icon(Icons.email_outlined),
                  ),
                  validator: (v) => BackendValidators.email(v),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: TextFormField(
                        controller: _telMovilCtrl,
                        keyboardType: TextInputType.phone,
                        maxLength: 10,
                        inputFormatters: [
                          FilteringTextInputFormatter.digitsOnly,
                        ],
                        decoration: const InputDecoration(
                          labelText: 'Teléfono móvil *',
                          counterText: '',
                        ),
                        validator: (v) => BackendValidators.telefono(v),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextFormField(
                        controller: _telAltCtrl,
                        keyboardType: TextInputType.phone,
                        maxLength: 10,
                        inputFormatters: [
                          FilteringTextInputFormatter.digitsOnly,
                        ],
                        decoration: const InputDecoration(
                          labelText: 'Tel. alternativo',
                          counterText: '',
                        ),
                        validator: (v) => BackendValidators.telefono(
                          v,
                          requiredField: false,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
            const SizedBox(height: 12),

            // Sección 3: Perfil Laboral e Ingresos
            _EditSectionCard(
              icon: Icons.work_outline,
              title: 'Perfil Laboral e Ingresos',
              children: [
                ModernSelectField<String>(
                  label: 'Ocupación / Profesión *',
                  sheetTitle: 'Selecciona tu ocupación',
                  placeholder: 'Selecciona una ocupación',
                  leadingIcon: Icons.work_outline,
                  searchable: true,
                  searchHint: 'Buscar ocupación o sector...',
                  value: _ocupacionSeleccionada,
                  options: ocupacionOptions,
                  onChanged: (val) =>
                      setState(() => _ocupacionSeleccionada = val),
                  validator: (v) {
                    if (v == null || v.trim().isEmpty) {
                      return 'Selecciona tu ocupación o profesión.';
                    }
                    return BackendValidators.soloLetrasRequerido(
                      v,
                      'La ocupación',
                      min: 3,
                      max: 100,
                    );
                  },
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _empresaCtrl,
                  decoration: const InputDecoration(
                    labelText: 'Empresa (mín. 3 caracteres) *',
                  ),
                  validator: BackendValidators.empresa,
                ),
                const SizedBox(height: 12),
                ModernSelectField<String>(
                  label: 'Ingreso mensual *',
                  sheetTitle: 'Selecciona tu ingreso mensual',
                  leadingIcon: Icons.payments_outlined,
                  mono: true,
                  value: _ingresoMensual,
                  options: ingresoOptions,
                  onChanged: (val) => setState(() => _ingresoMensual = val),
                  validator: (v) => BackendValidators.montoDecimal(
                    v,
                    'El ingreso mensual',
                    min: 0.01,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),

            // Sección 4: Domicilio Residencial (CP y Estado fijos, Colonia del CP editable)
            _EditSectionCard(
              icon: Icons.location_on_outlined,
              title: 'Domicilio Residencial',
              children: [
                Container(
                  width: double.infinity,
                  padding:
                      const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  decoration: BoxDecoration(
                    color: AppColors.background,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: AppColors.border),
                  ),
                  child: Row(
                    children: [
                      const Icon(
                        Icons.lock_outline,
                        size: 15,
                        color: AppColors.mutedText,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          'Código postal ${_cpCtrl.text} y entidad protegidos; puedes editar calle, números y colonia de este C.P.',
                          style: const TextStyle(
                            fontSize: 11.5,
                            color: AppColors.mutedText,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _calleCtrl,
                  decoration: const InputDecoration(
                    labelText: 'Calle (mín. 3 caracteres, sin "#") *',
                  ),
                  validator: (v) =>
                      BackendValidators.calleOColonia(v, 'La calle', max: 150),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: TextFormField(
                        controller: _numExtCtrl,
                        decoration: const InputDecoration(
                          labelText: 'Núm. Exterior *',
                        ),
                        validator: (v) => BackendValidators.numeroDomicilio(
                          v,
                          'El número exterior',
                          requiredField: true,
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextFormField(
                        controller: _numIntCtrl,
                        decoration: const InputDecoration(
                          labelText: 'Núm. Interior',
                        ),
                        validator: (v) => BackendValidators.numeroDomicilio(
                          v,
                          'El número interior',
                          requiredField: false,
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                ModernSelectField<String>(
                  label: 'Colonia (del C.P. ${_cpCtrl.text}) *',
                  sheetTitle: 'Selecciona tu colonia (C.P. ${_cpCtrl.text})',
                  placeholder: _loadingCp
                      ? 'Consultando colonias...'
                      : 'Selecciona una colonia de tu C.P.',
                  leadingIcon: Icons.location_city_outlined,
                  enabled: !(_loadingCp && coloniaOptions.isEmpty),
                  searchable: coloniaOptions.length > 6,
                  searchHint: 'Buscar colonia de este C.P....',
                  value: _coloniaSeleccionada,
                  options: coloniaOptions,
                  onChanged: (val) =>
                      setState(() => _coloniaSeleccionada = val),
                  validator: (val) => BackendValidators.calleOColonia(
                    val,
                    'La colonia',
                    max: 100,
                  ),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _municipioCtrl,
                  readOnly: true,
                  decoration: const InputDecoration(
                    labelText: 'Municipio / Alcaldía (fijo por C.P.)',
                    filled: true,
                    suffixIcon: Icon(Icons.lock_outline, size: 18),
                  ),
                  validator: (v) => BackendValidators.ubicacionGeografica(
                    v,
                    'El municipio',
                    min: 3,
                    max: 100,
                  ),
                ),
                const SizedBox(height: 12),
                TextFormField(
                  controller: _estadoCtrl,
                  readOnly: true,
                  decoration: const InputDecoration(
                    labelText: 'Estado (fijo por C.P.)',
                    filled: true,
                    suffixIcon: Icon(Icons.lock_outline, size: 18),
                  ),
                  validator: (v) => BackendValidators.ubicacionGeografica(
                    v,
                    'El estado',
                    min: 3,
                    max: 100,
                  ),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: TextFormField(
                        controller: _cpCtrl,
                        readOnly: true,
                        decoration: const InputDecoration(
                          labelText: 'Código Postal (fijo)',
                          filled: true,
                          suffixIcon: Icon(Icons.lock_outline, size: 18),
                        ),
                        validator: BackendValidators.codigoPostal,
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextFormField(
                        controller: _paisCtrl,
                        readOnly: true,
                        decoration: const InputDecoration(
                          labelText: 'País (fijo)',
                          filled: true,
                          suffixIcon: Icon(Icons.lock_outline, size: 18),
                        ),
                        validator: (v) => BackendValidators.ubicacionGeografica(
                          v,
                          'El país',
                          min: 3,
                          max: 50,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),

            // Sección 5: Identidad Fiscal y Seguridad (cuando está en modo reemplazo completo)
            if (_fullReplaceMode) ...[
              const SizedBox(height: 12),
              _EditSectionCard(
                icon: Icons.security_outlined,
                title: 'Identidad Fiscal y Seguridad',
                borderColor: AppColors.warning.withValues(alpha: 0.45),
                children: [
                  TextFormField(
                    controller: _curpCtrl,
                    maxLength: 18,
                    textCapitalization: TextCapitalization.characters,
                    decoration: const InputDecoration(
                      labelText: 'CURP (18 caracteres) *',
                      counterText: '',
                    ),
                    validator: BackendValidators.curp,
                  ),
                  const SizedBox(height: 12),
                  TextFormField(
                    controller: _rfcCtrl,
                    maxLength: 13,
                    textCapitalization: TextCapitalization.characters,
                    decoration: const InputDecoration(
                      labelText: 'RFC con homoclave *',
                      counterText: '',
                    ),
                    validator: BackendValidators.rfc,
                  ),
                  const SizedBox(height: 12),
                  TextFormField(
                    controller: _passwordCtrl,
                    obscureText: _obscurePassword,
                    decoration: InputDecoration(
                      labelText: 'Nueva contraseña segura *',
                      helperText:
                          'Mín. 8 caracteres: mayúscula, minúscula, número y símbolo',
                      suffixIcon: IconButton(
                        onPressed: () => setState(
                          () => _obscurePassword = !_obscurePassword,
                        ),
                        icon: Icon(
                          _obscurePassword
                              ? Icons.visibility_outlined
                              : Icons.visibility_off_outlined,
                        ),
                      ),
                    ),
                    validator: BackendValidators.passwordSegura,
                  ),
                ],
              ),
            ],
            const SizedBox(height: 20),
            FilledButton.icon(
              onPressed: _saving ? null : _save,
              icon: _saving
                  ? const SizedBox(
                      height: 20,
                      width: 20,
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        color: Colors.white,
                      ),
                    )
                  : const Icon(Icons.save_outlined),
              label: Text(_saving ? 'Guardando...' : 'Guardar cambios'),
            ),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }
}

class _EditSectionCard extends StatelessWidget {
  const _EditSectionCard({
    required this.icon,
    required this.title,
    required this.children,
    this.borderColor,
  });

  final IconData icon;
  final String title;
  final List<Widget> children;
  final Color? borderColor;

  @override
  Widget build(BuildContext context) {
    return Card(
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(18),
        side: BorderSide(color: borderColor ?? AppColors.border),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Icon(icon, size: 18, color: AppColors.secondary),
                const SizedBox(width: 8),
                Text(
                  title,
                  style: const TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.w800,
                    color: AppColors.primary,
                  ),
                ),
              ],
            ),
            const Divider(height: 20, color: Color(0xFFF1F5F9)),
            ...children,
          ],
        ),
      ),
    );
  }
}
