import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gestopago_app/app/theme/app_theme.dart';
import 'package:gestopago_app/core/network/api_error.dart';
import 'package:gestopago_app/core/network/strict_decimal_json.dart';
import 'package:gestopago_app/core/validation/backend_validators.dart';
import 'package:gestopago_app/core/widgets/app_feedback.dart';
import 'package:gestopago_app/features/auth/presentation/session_controller.dart';
import 'package:gestopago_app/features/catalogo_productos/data/producto_repository.dart';
import 'package:gestopago_app/features/pagos/data/pago_repository.dart';
import 'package:gestopago_app/features/pagos/presentation/pago_resultado_views.dart';
import 'package:uuid/uuid.dart';

enum _PagoPhase { captura, confirmacion, rechazado }

class PagoScreen extends ConsumerStatefulWidget {
  const PagoScreen({
    super.key,
    required this.producto,
  });

  final ProductItemDto producto;

  @override
  ConsumerState<PagoScreen> createState() => _PagoScreenState();
}

class _PagoScreenState extends ConsumerState<PagoScreen> {
  static const List<String> _quickAmounts = [
    '50.00',
    '100.00',
    '200.00',
    '500.00',
  ];

  final _formKey = GlobalKey<FormState>();
  final _montoCtrl = TextEditingController();
  final _telefonoCtrl = TextEditingController();
  final _referenciaCtrl = TextEditingController();
  final _totpCtrl = TextEditingController();

  String _idempotencyKey = _generateKey();
  _PagoPhase _phase = _PagoPhase.captura;
  bool _validating = false;
  bool _submitting = false;
  bool _resendingFailedTicket = false;
  bool _confirmadoExplicitamente = false;
  ValidarReferenciaResponseDto? _validacionResult;
  PagoServicioResponseDto? _comprobanteFallido;
  Object? _error;
  String? _validationSummary;

  static String _generateKey() =>
      'gp-${const Uuid().v4().replaceAll('-', '').substring(0, 20)}';

  String get _correoSesion {
    final session = ref.read(sessionControllerProvider);
    return (session.cliente?.correoElectronico ??
            session.loginResponse?.username ??
            '')
        .trim();
  }

  @override
  void initState() {
    super.initState();
    final p = widget.producto;
    if (p.esPrecioFijo && p.precio != null) {
      _montoCtrl.text = StrictDecimal.fromDouble(p.precio!).toStrictLiteral();
    }
  }

  @override
  void dispose() {
    _montoCtrl.dispose();
    _telefonoCtrl.dispose();
    _referenciaCtrl.dispose();
    _totpCtrl.dispose();
    super.dispose();
  }

  void _onParamChanged() {
    if (_validacionResult != null || _error != null || _validationSummary != null) {
      setState(() {
        _idempotencyKey = _generateKey();
        _validacionResult = null;
        _confirmadoExplicitamente = false;
        _error = null;
        _validationSummary = null;
      });
    }
  }

  Future<void> _validarReferencia() async {
    setState(() {
      _error = null;
      _validationSummary = null;
    });

    if (!(_formKey.currentState?.validate() ?? false)) {
      setState(() {
        _validationSummary =
            'Revisa los campos marcados antes de validar el servicio.';
      });
      return;
    }

    final numCuenta =
        ref.read(sessionControllerProvider).numeroCuentaPrincipal;
    if (numCuenta == null || numCuenta.isEmpty) {
      setState(() {
        _error =
            'No se encontró una cuenta de 16 dígitos asociada a tu perfil.';
      });
      return;
    }

    setState(() {
      _validating = true;
      _validacionResult = null;
      _confirmadoExplicitamente = false;
    });

    try {
      final p = widget.producto;
      final montoParsed = StrictDecimal.tryParse(_montoCtrl.text);
      final req = ValidarReferenciaRequestDto(
        numCuenta: numCuenta,
        idServicio: p.idServicio,
        idProducto: p.idProducto,
        referencia: p.esPagoServicio ? _referenciaCtrl.text : null,
        telefono: p.esRecargaTelefonica
            ? _telefonoCtrl.text
            : (_telefonoCtrl.text.trim().isNotEmpty
                ? _telefonoCtrl.text
                : null),
        monto: montoParsed,
      );

      final res =
          await ref.read(pagoRepositoryProvider).validarReferencia(req);
      if (!mounted) return;
      if (!res.valida) {
        setState(() {
          _error = res.mensaje.isNotEmpty
              ? res.mensaje
              : 'La referencia no pudo validarse con el servicio.';
        });
        return;
      }
      setState(() {
        _validacionResult = res;
        _idempotencyKey = _generateKey();
        _confirmadoExplicitamente = false;
        _phase = _PagoPhase.confirmacion;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = e);
    } finally {
      if (mounted) setState(() => _validating = false);
    }
  }

  Future<String?> _resolve2FaSecret() async {
    final totpActivo =
        ref.read(sessionControllerProvider).tieneGoogleAuthenticator;
    if (!totpActivo) {
      setState(() {
        _validationSummary =
            'Debes configurar y activar Google Authenticator dentro de Mi Perfil para poder comprar.';
      });
      return null;
    }
    final code = _totpCtrl.text.replaceAll(RegExp(r'\D'), '');
    if (code.length != 6) {
      setState(() {
        _validationSummary =
            'Ingresa el código de 6 dígitos de Google Authenticator para autorizar el pago.';
      });
      return null;
    }
    return code;
  }

  Future<void> _submit() async {
    final val = _validacionResult;
    if (val == null || !val.valida) {
      setState(() {
        _phase = _PagoPhase.captura;
        _error = 'Debes verificar el servicio antes de confirmar el pago.';
      });
      return;
    }
    if (val.saldoSuficiente == false) {
      setState(() {
        _validationSummary =
            'Tu saldo disponible es insuficiente para cubrir esta operación.';
      });
      return;
    }
    if (!_confirmadoExplicitamente) {
      setState(() {
        _validationSummary =
            'Marca la casilla de confirmación explícita para autorizar el cargo.';
      });
      return;
    }

    final numCuenta =
        ref.read(sessionControllerProvider).numeroCuentaPrincipal;
    if (numCuenta == null || numCuenta.isEmpty) {
      setState(() {
        _error =
            'No se encontró una cuenta de 16 dígitos asociada a tu perfil.';
      });
      return;
    }

    final factor2fa = await _resolve2FaSecret();
    if (factor2fa == null || !mounted) return;

    setState(() {
      _submitting = true;
      _error = null;
      _validationSummary = null;
    });

    try {
      final p = widget.producto;
      final montoToSend = StrictDecimal.tryParse(_montoCtrl.text) ??
          StrictDecimal.fromDouble(val.montoValidado ?? p.precio ?? 0);
      final correoSesion = _correoSesion;

      final telValidadoLimpio =
          limpiarIdentificadorComodin(val.telefonoNormalizado);
      final refValidadaLimpia =
          limpiarIdentificadorComodin(val.referenciaNormalizada);
      final telManual = _telefonoCtrl.text.trim();
      final refManual = _referenciaCtrl.text.trim();

      final req = PagoServicioRequestDto(
        numCuenta: numCuenta,
        idServicio: p.idServicio,
        idProducto: p.idProducto,
        monto: montoToSend,
        telefono: p.esRecargaTelefonica
            ? (telValidadoLimpio.isNotEmpty ? telValidadoLimpio : telManual)
            : (telManual.isNotEmpty ? telManual : null),
        referencia: p.esPagoServicio
            ? (refValidadaLimpia.isNotEmpty ? refValidadaLimpia : refManual)
            : null,
        codigo2fa: factor2fa,
        correoElectronico: correoSesion.isNotEmpty ? correoSesion : null,
      );

      final result = await ref.read(pagoRepositoryProvider).realizarPago(
            req,
            idempotencyKey: _idempotencyKey,
          );

      try {
        await ref
            .read(sessionControllerProvider.notifier)
            .refrescarSaldoActual();
      } catch (_) {}
      ref.read(historyRefreshSignalProvider.notifier).bump();

      if (!mounted) return;

      switch (result) {
        case PagoExitosoResult(:final comprobante):
          await Navigator.of(context).pushReplacement(
            MaterialPageRoute<void>(
              builder: (_) => PagoComprobanteScreen(
                comprobante: comprobante,
                tipoFront: p.tipoFront,
                destinatarioDefault: correoSesion,
                nombreDefault: ref
                    .read(sessionControllerProvider)
                    .loginResponse
                    ?.nombreCliente,
              ),
            ),
          );
        case PagoPendienteConciliacionResult(:final upc, :final mensaje):
          if (upc != null) {
            await Navigator.of(context).pushReplacement(
              MaterialPageRoute<void>(
                builder: (_) => PagoConciliacionScreen(
                  upc: upc,
                  mensajeInicial: mensaje,
                ),
              ),
            );
          } else {
            setState(() {
              _error = mensaje;
              _phase = _PagoPhase.rechazado;
            });
          }
      }
    } catch (e) {
      try {
        await ref
            .read(sessionControllerProvider.notifier)
            .refrescarSaldoActual();
      } catch (_) {}
      ref.read(historyRefreshSignalProvider.notifier).bump();
      if (!mounted) return;
      PagoServicioResponseDto? compFallido;
      if (e is ApiException && e.comprobanteRaw != null) {
        compFallido = PagoServicioResponseDto.fromJson(e.comprobanteRaw!);
      }
      setState(() {
        _error = e;
        _comprobanteFallido = compFallido;
        _phase = _PagoPhase.rechazado;
      });
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _reenviarTicketFallido(PagoServicioResponseDto ticket) async {
    final destino = _correoSesion;
    if (destino.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          behavior: SnackBarBehavior.floating,
          content: Text('No se encontró un correo activo en tu sesión.'),
        ),
      );
      return;
    }

    setState(() => _resendingFailedTicket = true);
    try {
      final session = ref.read(sessionControllerProvider);
      final res = await ref.read(pagoRepositoryProvider).enviarComprobante(
            ComprobanteEmailDto(
              destinatarioEmail: destino,
              destinatarioNombre: session.loginResponse?.nombreCliente ??
                  session.cliente?.nombreCompleto,
              numAutorizacion: ticket.numAutorizacion ?? 'NO AUTORIZADO',
              idTx: ticket.idTx,
              upc: ticket.upc.isNotEmpty ? ticket.upc : null,
              numCuenta: ticket.numCuenta,
              idServicio: ticket.idServicio,
              servicio: ticket.servicio,
              idProducto: ticket.idProducto,
              producto: ticket.producto,
              telefono: limpiarIdentificadorComodin(ticket.telefono).isNotEmpty
                  ? limpiarIdentificadorComodin(ticket.telefono)
                  : null,
              referencia:
                  limpiarIdentificadorComodin(ticket.referencia).isNotEmpty
                      ? limpiarIdentificadorComodin(ticket.referencia)
                      : null,
              montoPagado: ticket.montoPagado,
              legend: resolverLeyendaComprobante(
                ticket.legend ?? widget.producto.legend,
                ticket.servicio,
                exitoso: false,
              ),
              fechaProveedor: ticket.fechaProveedor,
              horaLocal: ticket.horaLocal,
              logoUrl: ticket.urlLogo,
              tipoFront: widget.producto.tipoFront,
              exitoso: false,
              codigoRespuesta:
                  ticket.codigo.isNotEmpty ? ticket.codigo : '-1',
              motivoRechazo: ticket.detalleProveedor ?? ticket.mensaje,
              saldoDisponibleActual: ticket.saldoDisponibleActual,
            ),
          );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          behavior: SnackBarBehavior.floating,
          content: Text(
            res.enviado
                ? res.mensaje
                : '${res.mensaje} ${res.errorDetalle ?? ''}'.trim(),
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          behavior: SnackBarBehavior.floating,
          content: Text('No fue posible enviar el ticket: $e'),
        ),
      );
    } finally {
      if (mounted) setState(() => _resendingFailedTicket = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.producto;
    final cuenta = ref.watch(sessionControllerProvider).cuentaPrincipal;
    final stepIndex = _phase == _PagoPhase.captura
        ? 0
        : (_phase == _PagoPhase.confirmacion ? 1 : 2);

    return Scaffold(
      appBar: AppBar(
        backgroundColor: AppColors.slate950,
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              p.producto,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
            ),
            Text(
              '${p.servicio} · ${p.etiquetaFlujo}',
              style: const TextStyle(fontSize: 11.5, color: Color(0xFF94A3B8)),
            ),
          ],
        ),
      ),
      body: Column(
        children: [
          PagoPhaseProgressBar(activeIndex: stepIndex),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.all(16),
              children: [
                if (_error != null && _phase != _PagoPhase.rechazado) ...[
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
                if (_phase == _PagoPhase.captura)
                  _buildPhase1Captura(p, cuenta?.numeroCuenta, cuenta?.saldo?.saldoDisponible)
                else if (_phase == _PagoPhase.confirmacion)
                  _buildPhase2Confirmacion(p, _validacionResult!)
                else
                  _buildPhase3CRechazado(),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPhase1Captura(
    ProductItemDto p,
    String? numCuenta,
    double? saldoDisponible,
  ) {
    final ayudaUrl = p.urlReferenciaAyuda?.trim();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    ServiceLogo(
                      urlLogo: p.urlLogo,
                      tipoFront: p.tipoFront,
                      size: 48,
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            p.producto,
                            style: const TextStyle(
                              fontWeight: FontWeight.w800,
                              fontSize: 15,
                              color: AppColors.primary,
                            ),
                          ),
                          Text(
                            p.servicio,
                            style: const TextStyle(
                              fontSize: 12.5,
                              color: AppColors.mutedText,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const Divider(height: 20, color: Color(0xFFF1F5F9)),
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Text(
                      'Disponible: ${formatMxn(saldoDisponible)}',
                      style: const TextStyle(
                        fontSize: 12.5,
                        fontWeight: FontWeight.w700,
                        color: Color(0xFF047857),
                      ),
                    ),
                    Text(
                      'Cuenta: ${maskCuenta(numCuenta)}',
                      style: const TextStyle(
                        fontFamily: 'monospace',
                        fontSize: 12,
                        color: AppColors.mutedText,
                      ),
                    ),
                  ],
                ),
                if (p.legend != null && p.legend!.trim().isNotEmpty) ...[
                  const SizedBox(height: 10),
                  Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AppColors.skySoft,
                      borderRadius: BorderRadius.circular(10),
                    ),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Icon(
                          Icons.info_outline,
                          size: 16,
                          color: AppColors.secondary,
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            p.legend!.trim(),
                            style: const TextStyle(
                              fontSize: 12,
                              color: AppColors.sky950,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Form(
              key: _formKey,
              autovalidateMode: AutovalidateMode.onUserInteraction,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const Text(
                    '1. Captura de Datos y Validación',
                    style: TextStyle(
                      fontSize: 15.5,
                      fontWeight: FontWeight.w800,
                      color: AppColors.primary,
                    ),
                  ),
                  const SizedBox(height: 12),
                  if (p.esPinOEntretenimiento) ...[
                    Container(
                      margin: const EdgeInsets.only(bottom: 12),
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: AppColors.violetSoft,
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: const Text(
                        'Producto digital / entretenimiento: no requiere número de referencia; recibirás tu PIN digital en el comprobante.',
                        style: TextStyle(
                          fontSize: 12,
                          color: AppColors.violet,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    TextFormField(
                      controller: _telefonoCtrl,
                      keyboardType: TextInputType.phone,
                      maxLength: 10,
                      inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                      onChanged: (_) => _onParamChanged(),
                      decoration: const InputDecoration(
                        labelText: 'Teléfono asociado (opcional, 10 dígitos)',
                        counterText: '',
                        hintText: '5512345678',
                      ),
                      validator: (v) => BackendValidators.telefono(
                        v,
                        requiredField: false,
                      ),
                    ),
                    const SizedBox(height: 12),
                  ],
                  if (p.esRecargaTelefonica) ...[
                    TextFormField(
                      controller: _telefonoCtrl,
                      keyboardType: TextInputType.phone,
                      maxLength: 10,
                      inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                      onChanged: (_) => _onParamChanged(),
                      decoration: const InputDecoration(
                        labelText: 'Número telefónico celular (10 dígitos) *',
                        prefixIcon: Icon(Icons.smartphone_outlined),
                        counterText: '',
                        hintText: '5512345678',
                      ),
                      validator: (v) => BackendValidators.telefono(v),
                    ),
                    const SizedBox(height: 12),
                  ],
                  if (p.esPagoServicio) ...[
                    TextFormField(
                      controller: _referenciaCtrl,
                      onChanged: (_) => _onParamChanged(),
                      decoration: InputDecoration(
                        labelText: p.tipoReferencia != null &&
                                p.tipoReferencia!.trim().isNotEmpty
                            ? 'Referencia (${p.tipoReferencia}) *'
                            : 'Referencia o línea de captura *',
                        prefixIcon: const Icon(Icons.receipt_outlined),
                        hintText: 'Ej. 25720381',
                      ),
                      validator: (v) => BackendValidators.referenciaPago(
                        v,
                        requiredField: true,
                      ),
                    ),
                    const SizedBox(height: 12),
                  ],
                  TextFormField(
                    controller: _montoCtrl,
                    readOnly: p.esPrecioFijo,
                    keyboardType: const TextInputType.numberWithOptions(
                      decimal: true,
                    ),
                    onChanged: (_) => _onParamChanged(),
                    decoration: InputDecoration(
                      labelText: p.esPrecioFijo
                          ? 'Importe fijo del producto *'
                          : 'Importe a pagar (1.00 - 10,000.00) *',
                      prefixText: r'$ ',
                      suffixText: 'MXN',
                      helperText: p.esPrecioFijo
                          ? 'Este producto tiene precio fijo definido'
                          : 'Ingresa un importe con hasta 2 decimales',
                    ),
                    validator: (v) => p.esPrecioFijo
                        ? BackendValidators.montoDecimal(v, 'El importe')
                        : BackendValidators.montoDecimal(
                            v,
                            'El importe',
                            min: 1.00,
                            max: 10000.00,
                          ),
                  ),
                  if (!p.esPrecioFijo) ...[
                    const SizedBox(height: 10),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        const Text(
                          'Importes rápidos:',
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w600,
                            color: AppColors.mutedText,
                          ),
                        ),
                        ..._quickAmounts.map((amt) {
                          final selected = _montoCtrl.text.trim() == amt;
                          return ChoiceChip(
                            label: Text(
                              '\$$amt',
                              style: const TextStyle(
                                fontFamily: 'monospace',
                                fontSize: 12,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            selected: selected,
                            onSelected: (_) {
                              setState(() {
                                _montoCtrl.text = amt;
                                _validationSummary = null;
                                _error = null;
                              });
                            },
                          );
                        }),
                      ],
                    ),
                  ],
                  if (p.esPagoServicio) ...[
                    const SizedBox(height: 12),
                    TextFormField(
                      controller: _telefonoCtrl,
                      keyboardType: TextInputType.phone,
                      maxLength: 10,
                      inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                      onChanged: (_) => _onParamChanged(),
                      decoration: const InputDecoration(
                        labelText: 'Teléfono asociado (opcional)',
                        counterText: '',
                      ),
                      validator: (v) => BackendValidators.telefono(
                        v,
                        requiredField: false,
                      ),
                    ),
                    if (p.precio != null && p.precio! > 0) ...[
                      const SizedBox(height: 8),
                      Text(
                        'Comisión estimada para este servicio: ${formatMxn(p.precio)}',
                        style: const TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: AppColors.secondary,
                        ),
                      ),
                    ],
                  ],
                  if (ayudaUrl != null && ayudaUrl.startsWith('http')) ...[
                    const SizedBox(height: 14),
                    Container(
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: AppColors.background,
                        borderRadius: BorderRadius.circular(12),
                        border: Border.all(color: AppColors.border),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const Text(
                            'Guía visual para localizar tu referencia:',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w700,
                              color: AppColors.mutedText,
                            ),
                          ),
                          const SizedBox(height: 8),
                          ClipRRect(
                            borderRadius: BorderRadius.circular(8),
                            child: Image.network(
                              ayudaUrl,
                              height: 140,
                              fit: BoxFit.contain,
                              errorBuilder: (_, _, _) => const SizedBox.shrink(),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                  const SizedBox(height: 18),
                  FilledButton(
                    onPressed: _validating ? null : _validarReferencia,
                    child: _validating
                        ? const SizedBox(
                            width: 20,
                            height: 20,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: Colors.white,
                            ),
                          )
                        : const Row(
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Text('Validar y continuar'),
                              SizedBox(width: 8),
                              Icon(Icons.arrow_forward_rounded, size: 18),
                            ],
                          ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildPhase2Confirmacion(
    ProductItemDto p,
    ValidarReferenciaResponseDto val,
  ) {
    final ayudaUrl = val.urlReferenciaAyuda?.trim() ?? p.urlReferenciaAyuda?.trim();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: AppColors.emeraldSoft,
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: AppColors.accent.withValues(alpha: 0.4)),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Icon(Icons.verified, color: AppColors.accent),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      '2. Referencia Verificada',
                      style: TextStyle(
                        fontWeight: FontWeight.w800,
                        fontSize: 14.5,
                        color: Color(0xFF065F46),
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      val.mensaje,
                      style: const TextStyle(
                        fontSize: 12.5,
                        color: Color(0xFF047857),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 12),
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'RESUMEN PREVIO AL CARGO',
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.w700,
                    letterSpacing: 0.9,
                    color: AppColors.mutedText,
                  ),
                ),
                const SizedBox(height: 10),
                _SummaryRow('Servicio', val.servicio),
                _SummaryRow('Producto', val.producto),
                if (limpiarIdentificadorComodin(val.referenciaNormalizada)
                        .isNotEmpty &&
                    p.esPagoServicio)
                  _SummaryRow(
                    'Referencia validada',
                    limpiarIdentificadorComodin(val.referenciaNormalizada),
                  ),
                if (limpiarIdentificadorComodin(val.telefonoNormalizado)
                        .isNotEmpty &&
                    (p.esRecargaTelefonica || p.esPinOEntretenimiento))
                  _SummaryRow(
                    'Teléfono validado',
                    limpiarIdentificadorComodin(val.telefonoNormalizado),
                  ),
                if (val.numCuentaEnmascarada != null)
                  _SummaryRow('Cuenta de cargo', val.numCuentaEnmascarada!),
                if (val.montoValidado != null)
                  _SummaryRow(
                    'Importe del servicio',
                    formatMxn(val.montoValidado),
                    bold: true,
                  ),
                if (val.comisionEstimada != null && val.comisionEstimada! > 0)
                  _SummaryRow(
                    'Comisión estimada',
                    formatMxn(val.comisionEstimada),
                  ),
                const Divider(height: 18, color: Color(0xFFF1F5F9)),
                if (val.saldoDisponibleActual != null)
                  _SummaryRow(
                    'Saldo disponible actual',
                    formatMxn(val.saldoDisponibleActual),
                    bold: true,
                    valueColor: val.saldoSuficiente == false
                        ? AppColors.danger
                        : const Color(0xFF047857),
                  ),
              ],
            ),
          ),
        ),
        if (val.saldoSuficiente == false) ...[
          const SizedBox(height: 10),
          Container(
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: AppColors.roseSoft,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: AppColors.danger.withValues(alpha: 0.35)),
            ),
            child: const Text(
              'Tu saldo disponible no es suficiente para cubrir esta operación.',
              style: TextStyle(
                fontSize: 12.5,
                fontWeight: FontWeight.w700,
                color: Color(0xFF9F1239),
              ),
            ),
          ),
        ],
        if (ayudaUrl != null && ayudaUrl.startsWith('http')) ...[
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Image.network(
                ayudaUrl,
                height: 130,
                fit: BoxFit.contain,
                errorBuilder: (_, _, _) => const SizedBox.shrink(),
              ),
            ),
          ),
        ],
        const SizedBox(height: 12),
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (_correoSesion.isNotEmpty) ...[
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.center,
                    children: [
                      const Icon(
                        Icons.mail_outline_rounded,
                        size: 16,
                        color: AppColors.mutedText,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: RichText(
                          text: TextSpan(
                            style: const TextStyle(
                              fontSize: 12.5,
                              color: AppColors.mutedText,
                              height: 1.35,
                            ),
                            children: [
                              const TextSpan(
                                text: 'Te enviaremos tu comprobante a ',
                              ),
                              TextSpan(
                                text: _correoSesion,
                                style: const TextStyle(
                                  fontWeight: FontWeight.w700,
                                  color: AppColors.primary,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                  const Divider(height: 24, color: Color(0xFFF1F5F9)),
                ],
                const Row(
                  children: [
                    Icon(
                      Icons.phonelink_lock_outlined,
                      size: 16,
                      color: AppColors.secondary,
                    ),
                    SizedBox(width: 6),
                    Text(
                      'GOOGLE AUTHENTICATOR (2FA)',
                      style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w800,
                        letterSpacing: 0.7,
                        color: AppColors.primary,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                if (ref
                    .watch(sessionControllerProvider)
                    .tieneGoogleAuthenticator) ...[
                  const Text(
                    'Ingresa el código temporal de 6 dígitos generado por Google Authenticator para autorizar tu compra:',
                    style: TextStyle(
                      fontSize: 12,
                      color: AppColors.mutedText,
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _totpCtrl,
                    keyboardType: TextInputType.number,
                    maxLength: 6,
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    onChanged: (_) {
                      if (_validationSummary != null) {
                        setState(() => _validationSummary = null);
                      }
                    },
                    decoration: const InputDecoration(
                      labelText: 'Código de 6 dígitos (Google Authenticator)',
                      counterText: '',
                      hintText: '000000',
                      prefixIcon: Icon(Icons.pin_outlined),
                    ),
                  ),
                ] else
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: AppColors.amberSoft,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(
                        color: AppColors.warning.withValues(alpha: 0.4),
                      ),
                    ),
                    child: const Text(
                      'Para poder comprar o pagar servicios debes configurar y activar Google Authenticator dentro de la pestaña Mi Perfil.',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: Color(0xFF92400E),
                      ),
                    ),
                  ),
                const SizedBox(height: 12),
                Material(
                  color: _confirmadoExplicitamente
                      ? AppColors.emeraldSoft
                      : AppColors.background,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(12),
                    side: BorderSide(
                      color: _confirmadoExplicitamente
                          ? AppColors.accent.withValues(alpha: 0.45)
                          : AppColors.border,
                    ),
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: CheckboxListTile(
                    contentPadding:
                        const EdgeInsets.symmetric(horizontal: 10, vertical: 2),
                    controlAffinity: ListTileControlAffinity.leading,
                    value: _confirmadoExplicitamente,
                    onChanged: _submitting
                        ? null
                        : (v) => setState(() {
                              _confirmadoExplicitamente = v ?? false;
                              _validationSummary = null;
                            }),
                    title: const Text(
                      'Confirmo que verifiqué el proveedor, referencia e importe de esta operación y autorizo el cargo definitivo a mi cuenta.',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton.icon(
                        onPressed: _submitting
                            ? null
                            : () => setState(() {
                                  _phase = _PagoPhase.captura;
                                  _validationSummary = null;
                                  _error = null;
                                }),
                        icon: const Icon(Icons.arrow_back_rounded, size: 17),
                        label: const Text('Modificar'),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      flex: 2,
                      child: FilledButton.icon(
                        style: FilledButton.styleFrom(
                          backgroundColor: AppColors.accent,
                        ),
                        onPressed: (_submitting ||
                                val.saldoSuficiente == false ||
                                !ref
                                    .watch(sessionControllerProvider)
                                    .tieneGoogleAuthenticator)
                            ? null
                            : _submit,
                        icon: _submitting
                            ? const SizedBox(
                                width: 18,
                                height: 18,
                                child: CircularProgressIndicator(
                                  strokeWidth: 2,
                                  color: Colors.white,
                                ),
                              )
                            : const Icon(Icons.check_circle_outline, size: 18),
                        label: Text(
                          _submitting
                              ? 'Procesando pago...'
                              : 'Confirmar y pagar',
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildPhase3CRechazado() {
    final p = widget.producto;
    final cuenta = ref.read(sessionControllerProvider).cuentaPrincipal;
    final apiEx = _error is ApiException ? _error as ApiException : null;
    final comp = _comprobanteFallido;
    final codigoResp = (comp != null && comp.codigo.isNotEmpty)
        ? comp.codigo
        : (apiEx?.codigoGestoPago?.isNotEmpty == true
            ? apiEx!.codigoGestoPago!
            : '-1');
    final upcRechazo = (comp != null && comp.upc.isNotEmpty)
        ? comp.upc
        : (apiEx?.upcPendiente ?? '');
    final montoIntentado = comp?.montoPagado ??
        (StrictDecimal.tryParse(_montoCtrl.text)?.asDouble ?? p.precio ?? 0.0);
    final respuestaPago = sintetizarRespuestaProveedor(
      codigoResp,
      (comp?.detalleProveedor != null &&
              comp!.detalleProveedor!.trim().isNotEmpty)
          ? comp.detalleProveedor!.trim()
          : _error?.toString(),
    );
    final saldoIntacto =
        comp?.saldoDisponibleActual ?? cuenta?.saldo?.saldoDisponible;
    final compRefLimpia = limpiarIdentificadorComodin(comp?.referencia);
    final compTelLimpio = limpiarIdentificadorComodin(comp?.telefono);
    final refOTel = compRefLimpia.isNotEmpty
        ? compRefLimpia
        : (_referenciaCtrl.text.trim().isNotEmpty
            ? _referenciaCtrl.text.trim()
            : (compTelLimpio.isNotEmpty
                ? compTelLimpio
                : (_telefonoCtrl.text.trim().isNotEmpty
                    ? _telefonoCtrl.text.trim()
                    : '')));

    final ticketParaCorreo = comp ??
        PagoServicioResponseDto(
          exitoso: false,
          codigo: codigoResp,
          mensaje: 'Ticket de Pago Fallido (Código $codigoResp)',
          detalleProveedor: respuestaPago,
          numAutorizacion: 'NO AUTORIZADO',
          upc: upcRechazo,
          numCuenta: cuenta?.numeroCuenta ?? '',
          idServicio: p.idServicio,
          servicio: p.servicio,
          idProducto: p.idProducto,
          producto: p.producto,
          telefono:
              _telefonoCtrl.text.trim().isNotEmpty ? _telefonoCtrl.text.trim() : null,
          referencia: _referenciaCtrl.text.trim().isNotEmpty
              ? _referenciaCtrl.text.trim()
              : null,
          montoPagado: montoIntentado,
          saldoDisponibleActual: saldoIntacto,
          legend: resolverLeyendaComprobante(p.legend, p.servicio, exitoso: false),
          urlLogo: p.urlLogo,
          emailEnviado: false,
        );

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          decoration: BoxDecoration(
            color: Colors.white,
            borderRadius: BorderRadius.circular(22),
            border: Border.all(
              color: AppColors.danger.withValues(alpha: 0.4),
            ),
            boxShadow: [
              BoxShadow(
                color: AppColors.primary.withValues(alpha: 0.06),
                blurRadius: 16,
                offset: const Offset(0, 6),
              ),
            ],
          ),
          child: Column(
            children: [
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(20),
                decoration: const BoxDecoration(
                  color: AppColors.roseSoft,
                  borderRadius: BorderRadius.vertical(
                    top: Radius.circular(21),
                  ),
                ),
                child: Column(
                  children: [
                    const CircleAvatar(
                      radius: 26,
                      backgroundColor: AppColors.danger,
                      child: Icon(
                        Icons.close_rounded,
                        color: Colors.white,
                        size: 30,
                      ),
                    ),
                    const SizedBox(height: 10),
                    const Text(
                      'Ticket de Pago Fallido',
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w800,
                        color: Color(0xFF881337),
                      ),
                    ),
                    const SizedBox(height: 12),
                    Text(
                      formatMxn(montoIntentado),
                      style: const TextStyle(
                        color: Color(0xFF881337),
                        fontSize: 28,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      'Sin cargo aplicado · Retención liberada inmediatamente',
                      style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w700,
                        color: Color(0xFF047857),
                      ),
                    ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text(
                          'Folio UPC',
                          style: TextStyle(
                            fontSize: 12.5,
                            color: AppColors.mutedText,
                          ),
                        ),
                        upcRechazo.isNotEmpty
                            ? CopyChip(
                                value: upcRechazo,
                                copyLabel: 'Folio UPC de ticket fallido',
                              )
                            : const Text(
                                'No asignado',
                                style: TextStyle(
                                  fontFamily: 'monospace',
                                  fontSize: 12.5,
                                  color: AppColors.mutedText,
                                ),
                              ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    _SummaryRow(
                      'Estatus de autorización',
                      'NO AUTORIZADO',
                      bold: true,
                      valueColor: AppColors.danger,
                    ),
                    _SummaryRow(
                      'Código respuesta GestoPago',
                      codigoResp,
                      bold: true,
                    ),
                    _SummaryRow(
                      'Servicio / Producto',
                      '${ticketParaCorreo.servicio} · ${ticketParaCorreo.producto}',
                    ),
                    _SummaryRow(
                      'Cuenta (sin afectación)',
                      maskCuenta(ticketParaCorreo.numCuenta),
                    ),
                    if (refOTel.isNotEmpty)
                      _SummaryRow('Referencia / Teléfono', refOTel),
                    const SizedBox(height: 8),
                    Container(
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: AppColors.roseSoft,
                        borderRadius: BorderRadius.circular(12),
                        border: Border.all(
                          color: AppColors.danger.withValues(alpha: 0.25),
                        ),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const Text(
                            'DETALLE DEL PROVEEDOR GESTOPAGO',
                            style: TextStyle(
                              fontSize: 10.5,
                              fontWeight: FontWeight.w800,
                              letterSpacing: 0.6,
                              color: Color(0xFF9F1239),
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            respuestaPago,
                            style: const TextStyle(
                              fontSize: 12.5,
                              fontWeight: FontWeight.w600,
                              color: Color(0xFF881337),
                            ),
                          ),
                        ],
                      ),
                    ),
                    const Divider(height: 20, color: Color(0xFFF1F5F9)),
                    if (saldoIntacto != null)
                      _SummaryRow(
                        'Saldo disponible intacto',
                        formatMxn(saldoIntacto),
                        bold: true,
                        valueColor: const Color(0xFF047857),
                      ),
                    _SummaryRow(
                      'Ticket por correo',
                      ticketParaCorreo.emailEnviado == true
                          ? 'Enviado a tu correo'
                          : 'Disponible para envío',
                    ),
                    const SizedBox(height: 10),
                    AclaracionesSoporteCard(
                      legend: ticketParaCorreo.legend ?? p.legend,
                      servicio: ticketParaCorreo.servicio,
                      exitoso: false,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        OutlinedButton.icon(
          onPressed: _resendingFailedTicket
              ? null
              : () => _reenviarTicketFallido(ticketParaCorreo),
          icon: _resendingFailedTicket
              ? const SizedBox(
                  width: 18,
                  height: 18,
                  child: CircularProgressIndicator(strokeWidth: 2),
                )
              : const Icon(Icons.email_outlined),
          label: const Text('Enviar o reenviar ticket fallido por correo'),
        ),
        const SizedBox(height: 10),
        FilledButton.icon(
          onPressed: () {
            setState(() {
              _idempotencyKey = _generateKey();
              _validacionResult = null;
              _comprobanteFallido = null;
              _confirmadoExplicitamente = false;
              _error = null;
              _phase = _PagoPhase.captura;
            });
          },
          icon: const Icon(Icons.refresh),
          label: const Text('Revisar datos e intentar de nuevo'),
        ),
        const SizedBox(height: 10),
        OutlinedButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Cerrar'),
        ),
      ],
    );
  }
}

class PagoPhaseProgressBar extends StatelessWidget {
  const PagoPhaseProgressBar({super.key, required this.activeIndex});

  final int activeIndex;

  static const _labels = [
    '1. Validación',
    '2. Autorización',
    '3. Comprobante',
  ];

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: const BoxDecoration(
        color: Colors.white,
        border: Border(bottom: BorderSide(color: AppColors.border)),
      ),
      child: Row(
        children: List.generate(_labels.length, (idx) {
          final done = idx < activeIndex;
          final active = idx == activeIndex;
          return Expanded(
            child: Container(
              margin: EdgeInsets.only(right: idx < _labels.length - 1 ? 8 : 0),
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 7),
              decoration: BoxDecoration(
                color: active
                    ? AppColors.skySoft
                    : done
                        ? AppColors.emeraldSoft
                        : AppColors.background,
                borderRadius: BorderRadius.circular(10),
                border: Border.all(
                  color: active
                      ? AppColors.secondary
                      : done
                          ? AppColors.accent.withValues(alpha: 0.4)
                          : AppColors.border,
                ),
              ),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  if (done) ...[
                    const Icon(
                      Icons.check_circle,
                      size: 13,
                      color: AppColors.accent,
                    ),
                    const SizedBox(width: 4),
                  ],
                  Flexible(
                    child: Text(
                      _labels[idx],
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w700,
                        color: active
                            ? AppColors.secondary
                            : done
                                ? const Color(0xFF047857)
                                : AppColors.mutedText,
                      ),
                    ),
                  ),
                ],
              ),
            ),
          );
        }),
      ),
    );
  }
}

class _SummaryRow extends StatelessWidget {
  const _SummaryRow(
    this.label,
    this.value, {
    this.bold = false,
    this.valueColor,
  });

  final String label;
  final String value;
  final bool bold;
  final Color? valueColor;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            flex: 2,
            child: Text(
              label,
              style: const TextStyle(fontSize: 12.5, color: AppColors.mutedText),
            ),
          ),
          Expanded(
            flex: 3,
            child: Text(
              value,
              textAlign: TextAlign.right,
              style: TextStyle(
                fontSize: bold ? 14.5 : 13,
                fontWeight: bold ? FontWeight.w800 : FontWeight.w600,
                color: valueColor ?? AppColors.primary,
              ),
            ),
          ),
        ],
      ),
    );
  }
}
