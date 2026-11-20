import React, { useEffect, useState } from 'react';
import {
  ArrowLeft,
  ArrowRight,
  Check,
  CheckCircle2,
  Clock,
  Info,
  Loader2,
  Mail,
  Printer,
  QrCode,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  XCircle,
} from 'lucide-react';
import { ModalShell } from '../../../core/components/ModalShell';
import { useToast } from '../../../core/components/ToastContext';
import {
  CopyChip,
  ErrorBanner,
  FieldError,
  ServiceLogo,
  StatusBadge,
  ValidationSummary,
} from '../../../core/components/UiPrimitives';
import { ApiException } from '../../../core/network/apiError';
import { StrictDecimal } from '../../../core/network/strictDecimal';
import { useSession } from '../../../core/session/SessionContext';
import {
  formatFecha,
  formatMxn,
  limpiarIdentificadorComodin,
  maskCuenta,
  resolverLeyendaComprobante,
  sintetizarRespuestaProveedor,
} from '../../../core/utils/formatters';
import {
  BackendValidators,
  collectValidationErrors,
  FieldErrors,
} from '../../../core/validation/backendValidators';
import {
  esMontoFijo,
  esPinEntretenimiento,
  etiquetaFlujo,
  ProductItemDto,
} from '../../catalogo_productos/data/productoRepository';
import {
  generarIdempotencyKey,
  PagoEstatusResponseDto,
  pagoRepository,
  PagoServicioResponseDto,
  ValidarReferenciaResponseDto,
} from '../data/pagoRepository';

interface PagoFlowModalProps {
  open: boolean;
  producto: ProductItemDto | null;
  onClose: () => void;
  onPaymentCompleted?: () => void;
  onConfigureTwoFa?: () => void;
}

type FlowPhase =
  | { kind: 'captura' }
  | { kind: 'confirmacion'; validacion: ValidarReferenciaResponseDto }
  | { kind: 'exitoso'; comprobante: PagoServicioResponseDto }
  | { kind: 'pendiente'; upc?: string; mensaje: string }
  | { kind: 'rechazado'; error: unknown };

const QUICK_AMOUNTS = ['50.00', '100.00', '200.00', '500.00'];

export const PagoFlowModal: React.FC<PagoFlowModalProps> = ({
  open,
  producto,
  onClose,
  onPaymentCompleted,
  onConfigureTwoFa,
}) => {
  const { sesion, cliente, cuentaActiva, saldoActual, refreshPerfilYSaldo } = useSession();
  const { notify } = useToast();

  const [referencia, setReferencia] = useState('');
  const [telefono, setTelefono] = useState('');
  const [montoStr, setMontoStr] = useState('');

  const [phase, setPhase] = useState<FlowPhase>({ kind: 'captura' });
  const [errors, setErrors] = useState<FieldErrors>({});
  const [summaryMsg, setSummaryMsg] = useState<string | null>(null);
  const [summaryCount, setSummaryCount] = useState<number>(0);
  const [apiError, setApiError] = useState<unknown>(null);
  const [validating, setValidating] = useState(false);

  // Step 2 confirmation state (Google Authenticator 6-digit TOTP only)
  const [confirmed, setConfirmed] = useState(false);
  const [codigoTotp, setCodigoTotp] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState('');
  const [submittingPayment, setSubmittingPayment] = useState(false);

  // Step 3 receipt / status state
  const [liveStatus, setLiveStatus] = useState<PagoEstatusResponseDto | null>(null);
  const [checkingLive, setCheckingLive] = useState(false);
  const [emailDestError, setEmailDestError] = useState<string | null>(null);
  const [sendingEmail, setSendingEmail] = useState(false);
  const [emailSentMsg, setEmailSentMsg] = useState<string | null>(null);

  const correoSesion = (cliente?.correoElectronico || sesion?.username || '').trim();
  const totpConfigurado = Boolean(cliente?.totpActivo ?? sesion?.totpActivo);

  const setFieldValidation = (key: string, message: string | null) => {
    setErrors((prev) => ({ ...prev, [key]: message ?? undefined }));
    if (!message && summaryMsg) {
      setSummaryMsg(null);
    }
  };

  const clearField = (key: string) => {
    if (errors[key]) {
      setErrors((prev) => ({ ...prev, [key]: undefined }));
    }
    if (summaryMsg) {
      setSummaryMsg(null);
    }
  };

  useEffect(() => {
    if (open && producto) {
      setReferencia('');
      setTelefono('');
      const initialMonto =
        esMontoFijo(producto) && (producto.precio ?? 0) > 0
          ? StrictDecimal.fromNumber(producto.precio ?? 0).toStrictLiteral()
          : '';
      setMontoStr(initialMonto);
      setEmailDestError(null);
      setEmailSentMsg(null);
      setPhase({ kind: 'captura' });
      setErrors({});
      setSummaryMsg(null);
      setSummaryCount(0);
      setApiError(null);
      setConfirmed(false);
      setCodigoTotp('');
      setIdempotencyKey(generarIdempotencyKey());
      setLiveStatus(null);
    }
  }, [open, producto]);

  if (!producto) return null;

  const isPin = esPinEntretenimiento(producto);
  const isRecargaTelefonica = producto.tipoFront === 1 && !isPin;
  const isServicioConRef = producto.tipoFront !== 1;
  const isFijo = esMontoFijo(producto);
  const disponible = saldoActual?.saldoDisponible ?? cuentaActiva?.saldo?.saldoDisponible ?? 0;

  const currentStepIndex =
    phase.kind === 'captura' ? 0 : phase.kind === 'confirmacion' ? 1 : 2;

  const handleValidateReference = async (e: React.FormEvent) => {
    e.preventDefault();
    setApiError(null);

    if (!cuentaActiva?.numeroCuenta) {
      setSummaryMsg('Selecciona una cuenta activa para realizar el pago.');
      setSummaryCount(1);
      return;
    }

    const resCheck = collectValidationErrors({
      identificador: isRecargaTelefonica
        ? BackendValidators.telefono(telefono, true)
        : isPin
        ? BackendValidators.telefono(telefono, false)
        : BackendValidators.referenciaPago(referencia, true),
      monto: isFijo
        ? null
        : BackendValidators.montoDecimal(montoStr, 'El importe a pagar', 1.0, 10000.0),
    });

    if (!resCheck.valid) {
      setErrors(resCheck.errors);
      setSummaryMsg(resCheck.firstError);
      setSummaryCount(resCheck.errorCount);
      return;
    }

    const parsedMonto = StrictDecimal.tryParse(montoStr);
    if (!parsedMonto) {
      setErrors({ monto: 'Ingresa un importe válido con máximo 2 decimales.' });
      setSummaryMsg('Ingresa un importe válido con máximo 2 decimales.');
      setSummaryCount(1);
      return;
    }

    setErrors({});
    setSummaryMsg(null);
    setValidating(true);
    try {
      const telLimpio = telefono.trim();
      const res = await pagoRepository.validarReferencia({
        numCuenta: cuentaActiva.numeroCuenta,
        idServicio: producto.idServicio,
        idProducto: producto.idProducto,
        referencia: isServicioConRef ? referencia.trim() : undefined,
        telefono: isRecargaTelefonica ? telLimpio : telLimpio || undefined,
        monto: parsedMonto,
      });

      if (!res.valida) {
        const msg = res.mensaje || 'La referencia ingresada no es válida para este servicio.';
        setErrors({ identificador: msg });
        setSummaryMsg(msg);
        setSummaryCount(1);
        return;
      }

      setConfirmed(false);
      setIdempotencyKey(generarIdempotencyKey());
      setPhase({ kind: 'confirmacion', validacion: res });
    } catch (err) {
      setApiError(err);
    } finally {
      setValidating(false);
    }
  };

  const handleConfirmPayment = async (validacion: ValidarReferenciaResponseDto) => {
    setApiError(null);

    if (!cuentaActiva?.numeroCuenta) {
      setSummaryMsg('Cuenta activa no disponible.');
      setSummaryCount(1);
      return;
    }
    if (validacion.saldoSuficiente === false) {
      setSummaryMsg('Tu saldo disponible es insuficiente para cubrir esta operación.');
      setSummaryCount(1);
      return;
    }

    if (!totpConfigurado) {
      setSummaryMsg(
        'Para poder comprar debes configurar y activar Google Authenticator dentro de Mi Perfil.'
      );
      setSummaryCount(1);
      return;
    }

    const cleanTotp = codigoTotp.replace(/\D/g, '');

    const confirmCheck = collectValidationErrors({
      codigoTotp:
        cleanTotp.length !== 6
          ? 'Ingresa el código de 6 dígitos de Google Authenticator para autorizar el pago.'
          : null,
      confirmed: !confirmed
        ? 'Marca la casilla de confirmación explícita antes de autorizar el cargo.'
        : null,
    });

    if (!confirmCheck.valid) {
      setErrors(confirmCheck.errors);
      setSummaryMsg(confirmCheck.firstError);
      setSummaryCount(confirmCheck.errorCount);
      return;
    }

    setErrors({});
    setSummaryMsg(null);

    const montoToSend =
      StrictDecimal.tryParse(montoStr) ??
      StrictDecimal.fromNumber(validacion.montoValidado ?? producto.precio ?? 0);

    setSubmittingPayment(true);
    try {
      const telValidadoReal = limpiarIdentificadorComodin(validacion.telefonoNormalizado);
      const refValidadaReal = limpiarIdentificadorComodin(validacion.referenciaNormalizada);
      const outcome = await pagoRepository.realizarPago({
        numCuenta: cuentaActiva.numeroCuenta,
        idServicio: producto.idServicio,
        idProducto: producto.idProducto,
        monto: montoToSend,
        telefono: isRecargaTelefonica
          ? telValidadoReal || telefono.trim()
          : telefono.trim() || undefined,
        referencia: isServicioConRef ? refValidadaReal || referencia.trim() : undefined,
        twoFactor: cleanTotp,
        correoElectronico: correoSesion || undefined,
        idempotencyKey,
      });

      await refreshPerfilYSaldo();
      onPaymentCompleted?.();

      if (outcome.kind === 'exitoso') {
        notify({
          title: 'Pago aplicado con éxito',
          description: `${producto.producto} · ${formatMxn(outcome.comprobante.montoPagado)}`,
          variant: 'success',
        });
        setPhase({ kind: 'exitoso', comprobante: outcome.comprobante });
      } else {
        notify({
          title: 'Pago en verificación',
          description: outcome.upc ? `Folio UPC: ${outcome.upc}` : outcome.mensaje,
          variant: 'warning',
        });
        setPhase({
          kind: 'pendiente',
          upc: outcome.upc,
          mensaje: outcome.mensaje,
        });
      }
    } catch (err) {
      try {
        await refreshPerfilYSaldo();
      } catch {
        // Ignore refresh error on rejected payment
      }
      onPaymentCompleted?.();
      setEmailSentMsg(null);
      setEmailDestError(null);
      setPhase({ kind: 'rechazado', error: err });
    } finally {
      setSubmittingPayment(false);
    }
  };

  const handleConsultarEstatusVivo = async (upc: string) => {
    setCheckingLive(true);
    setApiError(null);
    try {
      const est = await pagoRepository.consultarEstatusPorUpc(upc);
      setLiveStatus(est);
      await refreshPerfilYSaldo();
      onPaymentCompleted?.();
      notify({
        title: 'Estatus actualizado',
        description: `UPC ${upc}: ${est.estatus}`,
        variant: 'info',
      });
    } catch (err) {
      setApiError(err);
    } finally {
      setCheckingLive(false);
    }
  };

  const handleReenviarComprobante = async (
    e: React.FormEvent,
    comp: PagoServicioResponseDto,
    esExitoso = true
  ) => {
    e.preventDefault();
    setEmailSentMsg(null);
    if (!correoSesion) {
      setEmailDestError('No se encontró un correo electrónico activo en tu sesión.');
      return;
    }
    setEmailDestError(null);
    setSendingEmail(true);
    try {
      const resolvedLegend = resolverLeyendaComprobante(
        comp.legend ?? producto.legend,
        comp.servicio ?? producto.servicio,
        esExitoso
      );
      const res = await pagoRepository.enviarComprobanteEmail({
        destinatarioEmail: correoSesion,
        destinatarioNombre: cliente?.nombreCompleto ?? cliente?.nombre,
        numAutorizacion: comp.numAutorizacion,
        idTx: comp.idTx,
        upc: comp.upc,
        numCuenta: comp.numCuenta ?? cuentaActiva?.numeroCuenta,
        idServicio: comp.idServicio ?? producto.idServicio,
        servicio: comp.servicio ?? producto.servicio,
        idProducto: comp.idProducto ?? producto.idProducto,
        producto: comp.producto ?? producto.producto,
        telefono: limpiarIdentificadorComodin(comp.telefono) || undefined,
        referencia: limpiarIdentificadorComodin(comp.referencia) || undefined,
        montoPagado:
          comp.montoPagado !== undefined ? StrictDecimal.fromNumber(comp.montoPagado) : undefined,
        comision: comp.comision !== undefined ? StrictDecimal.fromNumber(comp.comision) : undefined,
        pin: comp.pin,
        legend: resolvedLegend,
        fechaProveedor: comp.fechaProveedor,
        horaLocal: comp.horaLocal,
        logoUrl: comp.urlLogo ?? producto.urlLogo ?? undefined,
        tipoFront: producto.tipoFront,
        exitoso: esExitoso,
        codigoRespuesta: esExitoso ? comp.codigo : comp.codigo || '-1',
        motivoRechazo: esExitoso ? undefined : comp.detalleProveedor || comp.mensaje,
        saldoDisponibleActual:
          comp.saldoDisponibleActual !== undefined
            ? StrictDecimal.fromNumber(comp.saldoDisponibleActual)
            : undefined,
      });
      if (res.enviado !== false) {
        const msg =
          res.mensaje ||
          (esExitoso
            ? 'Comprobante enviado correctamente.'
            : 'Ticket de pago fallido enviado correctamente.');
        setEmailSentMsg(msg);
        notify({
          title: esExitoso ? 'Comprobante enviado' : 'Ticket de rechazo enviado',
          description: correoSesion,
          variant: 'success',
        });
      } else {
        setEmailDestError(res.mensaje || 'No fue posible enviar el ticket por correo.');
      }
    } catch (err) {
      setEmailDestError(err instanceof Error ? err.message : 'Error al reenviar correo.');
    } finally {
      setSendingEmail(false);
    }
  };

  return (
    <ModalShell
      open={open}
      onClose={onClose}
      preventClose={validating || submittingPayment}
      maxWidthClass="max-w-2xl"
      title={producto.producto}
      subtitle={`${producto.servicio} · ${etiquetaFlujo(producto)}`}
      icon={
        <ServiceLogo
          urlLogo={producto.urlLogo}
          alt={producto.servicio}
          tipoFront={producto.tipoFront}
        />
      }
      subheader={
        <div className="border-b border-slate-100 bg-slate-50/80 px-5 py-3 sm:px-6">
          <div className="grid grid-cols-3 gap-2">
            {['1. Validación', '2. Autorización', '3. Comprobante'].map((label, idx) => {
              const done = idx < currentStepIndex;
              const active = idx === currentStepIndex;
              return (
                <div
                  key={label}
                  className={`flex items-center gap-1.5 rounded-xl border px-2.5 py-1.5 text-xs font-semibold ${
                    active
                      ? 'border-gp-secondary bg-white text-gp-secondary shadow-sm'
                      : done
                      ? 'border-emerald-200 bg-emerald-50/80 text-emerald-700'
                      : 'border-slate-200/70 bg-white/60 text-slate-400'
                  }`}
                >
                  {done && <Check className="h-3.5 w-3.5 shrink-0 text-emerald-600" />}
                  <span className="truncate">{label}</span>
                </div>
              );
            })}
          </div>
        </div>
      }
    >
      <ErrorBanner error={apiError} onDismiss={() => setApiError(null)} className="mb-4" />

      {/* PHASE 1: CAPTURE & VALIDATE REFERENCE */}
      {phase.kind === 'captura' && (
        <form noValidate onSubmit={handleValidateReference} className="space-y-4">
          <ValidationSummary
            message={summaryMsg}
            errorCount={summaryCount}
            onDismiss={() => setSummaryMsg(null)}
          />

          <div className="rounded-2xl border border-gp-border bg-slate-50/90 p-4 text-xs text-slate-700">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span>
                Saldo disponible:{' '}
                <strong className="font-mono text-emerald-700">{formatMxn(disponible)}</strong>
              </span>
              <span className="font-mono text-gp-muted">
                Cuenta cargo: {maskCuenta(cuentaActiva?.numeroCuenta)}
              </span>
            </div>
            {producto.legend && (
              <p className="mt-2.5 flex items-start gap-2 border-t border-slate-200/70 pt-2.5 text-slate-600">
                <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-gp-secondary" />
                <span>{producto.legend}</span>
              </p>
            )}
          </div>

          {isPin ? (
            <div className="space-y-3">
              <div className="rounded-2xl border border-indigo-200/80 bg-indigo-50/70 p-3.5 text-xs font-medium text-indigo-950">
                Producto digital / entretenimiento: no es obligatorio ingresar teléfono ni número de
                referencia; recibirás tu código PIN en pantalla y en tu correo.
              </div>
              <div>
                <label className="input-label">
                  Teléfono asociado <span className="font-normal text-gp-muted">(opcional, 10 dígitos)</span>
                </label>
                <input
                  className={`input-field font-mono text-base tracking-wider ${
                    errors.identificador ? 'input-field-error' : ''
                  }`}
                  inputMode="numeric"
                  maxLength={10}
                  value={telefono}
                  onChange={(e) => {
                    const next = e.target.value.replace(/\D/g, '');
                    setTelefono(next);
                    setFieldValidation('identificador', BackendValidators.telefono(next, false));
                  }}
                  placeholder="5512345678"
                />
                <FieldError message={errors.identificador} />
              </div>
            </div>
          ) : isRecargaTelefonica ? (
            <div>
              <label className="input-label">
                Número telefónico celular (10 dígitos) <span className="text-rose-500">*</span>
              </label>
              <input
                className={`input-field font-mono text-base tracking-wider ${
                  errors.identificador ? 'input-field-error' : ''
                }`}
                inputMode="numeric"
                autoFocus
                maxLength={10}
                value={telefono}
                onChange={(e) => {
                  const next = e.target.value.replace(/\D/g, '');
                  setTelefono(next);
                  setFieldValidation('identificador', BackendValidators.telefono(next, true));
                }}
                placeholder="5512345678"
              />
              <FieldError message={errors.identificador} />
            </div>
          ) : (
            <div>
              <label className="input-label">
                Referencia o línea de captura (alfanumérica){' '}
                <span className="text-rose-500">*</span>
              </label>
              <input
                className={`input-field font-mono text-base ${
                  errors.identificador ? 'input-field-error' : ''
                }`}
                autoFocus
                maxLength={100}
                value={referencia}
                onChange={(e) => {
                  const next = e.target.value;
                  setReferencia(next);
                  setFieldValidation(
                    'identificador',
                    BackendValidators.referenciaPago(next, true)
                  );
                }}
                placeholder="Ej. 25720381"
              />
              <FieldError message={errors.identificador} />
            </div>
          )}

          <div>
            <label className="input-label">
              Importe a pagar <span className="text-rose-500">*</span>
            </label>
            <div className="relative">
              <span className="pointer-events-none absolute left-3.5 top-1/2 -translate-y-1/2 text-sm font-bold text-gp-muted">
                $
              </span>
              <input
                type="text"
                inputMode="decimal"
                className={`input-field pl-8 pr-14 font-mono text-base font-bold ${
                  errors.monto ? 'input-field-error' : ''
                }`}
                value={montoStr}
                disabled={isFijo}
                onChange={(e) => {
                  const next = e.target.value;
                  setMontoStr(next);
                  setFieldValidation(
                    'monto',
                    BackendValidators.montoDecimal(next, 'El importe a pagar', 1.0, 10000.0)
                  );
                }}
                placeholder="100.00"
              />
              <span className="pointer-events-none absolute right-3.5 top-1/2 -translate-y-1/2 text-xs font-bold text-gp-muted">
                MXN
              </span>
            </div>
            <FieldError message={errors.monto} />

            {!isFijo && (
              <div className="mt-2 flex flex-wrap items-center gap-1.5">
                <span className="mr-1 text-[11px] font-medium text-gp-muted">Importes rápidos:</span>
                {QUICK_AMOUNTS.map((amt) => (
                  <button
                    key={amt}
                    type="button"
                    onClick={() => {
                      setMontoStr(amt);
                      clearField('monto');
                    }}
                    className={`rounded-lg border px-2.5 py-1 font-mono text-xs font-semibold transition ${
                      montoStr === amt
                        ? 'border-gp-secondary bg-sky-50 text-gp-secondary'
                        : 'border-slate-200 bg-white text-slate-600 hover:border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    ${amt}
                  </button>
                ))}
              </div>
            )}

            {!isFijo && (producto.precio ?? 0) > 0 && producto.tipoFront === 2 && (
              <p className="mt-1.5 text-xs text-gp-muted">
                Comisión estimada para este servicio: {formatMxn(producto.precio)}
              </p>
            )}
          </div>

          {producto.urlReferenciaAyuda && (
            <div className="rounded-2xl border border-gp-border bg-slate-50/50 p-3.5 text-xs">
              <p className="mb-2 font-semibold text-gp-muted">
                Guía visual para localizar tu referencia en el recibo:
              </p>
              <img
                src={producto.urlReferenciaAyuda}
                alt="Ayuda visual de referencia"
                className="max-h-40 rounded-xl object-contain"
              />
            </div>
          )}

          <div className="flex justify-end gap-2.5 border-t border-gp-border pt-4">
            <button type="button" onClick={onClose} className="btn-secondary">
              Cancelar
            </button>
            <button type="submit" disabled={validating} className="btn-primary">
              {validating ? (
                <>
                  <Loader2 className="h-4 w-4 animate-spin" />
                  Validando referencia...
                </>
              ) : (
                <>
                  Validar y continuar
                  <ArrowRight className="h-4 w-4" />
                </>
              )}
            </button>
          </div>
        </form>
      )}

      {/* PHASE 2: VALIDATED SUMMARY & EXPLICIT CONFIRMATION */}
      {phase.kind === 'confirmacion' && (
        <div className="space-y-4">
          <ValidationSummary
            message={summaryMsg}
            errorCount={summaryCount}
            onDismiss={() => setSummaryMsg(null)}
          />

          <div className="flex items-start gap-3 rounded-2xl border border-emerald-200 bg-emerald-50/90 p-4">
            <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-emerald-600" />
            <div>
              <p className="text-sm font-bold text-emerald-900">Referencia verificada</p>
              <p className="mt-0.5 text-xs text-emerald-800">{phase.validacion.mensaje}</p>
            </div>
          </div>

          <div className="rounded-2xl border border-gp-border bg-slate-50/80 p-4 text-sm">
            <h4 className="mb-3 text-xs font-bold uppercase tracking-wider text-gp-muted">
              Resumen previo al cargo
            </h4>
            <div className="space-y-2 text-xs sm:text-sm">
              <div className="flex justify-between gap-3">
                <span className="text-gp-muted">Servicio / Producto</span>
                <span className="text-right font-semibold text-gp-primary">
                  {phase.validacion.servicio} · {phase.validacion.producto}
                </span>
              </div>
              {(() => {
                const valorConfirmado = isServicioConRef
                  ? limpiarIdentificadorComodin(phase.validacion.referenciaNormalizada)
                  : limpiarIdentificadorComodin(phase.validacion.telefonoNormalizado);
                if (!valorConfirmado) return null;
                return (
                  <div className="flex justify-between gap-3">
                    <span className="text-gp-muted">
                      {isServicioConRef ? 'Referencia validada' : 'Teléfono validado'}
                    </span>
                    <span className="font-mono font-bold text-gp-primary">{valorConfirmado}</span>
                  </div>
                );
              })()}
              <div className="flex justify-between gap-3">
                <span className="text-gp-muted">Cuenta de cargo</span>
                <span className="font-mono text-gp-primary">
                  {phase.validacion.numCuentaEnmascarada}
                </span>
              </div>
              <div className="flex justify-between gap-3">
                <span className="text-gp-muted">Importe del servicio</span>
                <span className="font-mono font-bold text-gp-primary tabular-nums">
                  {formatMxn(phase.validacion.montoValidado)}
                </span>
              </div>
              {(phase.validacion.comisionEstimada ?? 0) > 0 && (
                <div className="flex justify-between gap-3">
                  <span className="text-gp-muted">Comisión estimada</span>
                  <span className="font-mono font-medium text-gp-primary tabular-nums">
                    {formatMxn(phase.validacion.comisionEstimada)}
                  </span>
                </div>
              )}
              <div className="flex justify-between gap-3 border-t border-slate-200/80 pt-2.5">
                <span className="font-semibold text-gp-primary">Saldo disponible actual</span>
                <span
                  className={`font-mono font-bold tabular-nums ${
                    phase.validacion.saldoSuficiente === false
                      ? 'text-rose-600'
                      : 'text-emerald-700'
                  }`}
                >
                  {formatMxn(phase.validacion.saldoDisponibleActual)}
                </span>
              </div>
            </div>
          </div>

          {phase.validacion.saldoSuficiente === false && (
            <div className="rounded-2xl border border-rose-200 bg-rose-50 p-3.5 text-xs font-semibold text-rose-800">
              Tu saldo disponible no es suficiente para cubrir esta operación.
            </div>
          )}

          {/* Discrete, friendly receipt email notice */}
          {correoSesion && (
            <p className="flex items-center gap-2 px-1 text-xs text-slate-500">
              <Mail className="h-3.5 w-3.5 shrink-0 text-slate-400" />
              <span>
                Te enviaremos tu comprobante a{' '}
                <span className="font-medium text-slate-700">{correoSesion}</span>
              </span>
            </p>
          )}

          {/* 2FA Factor: Exclusively Google Authenticator */}
          <div className="rounded-2xl border border-gp-border p-4">
            <div className="mb-2.5 flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-xs font-bold uppercase tracking-wide text-gp-muted">
                <ShieldCheck className="h-4 w-4 text-gp-secondary" />
                Autenticación Google Authenticator (2FA)
              </div>
              <span
                className={`rounded-full px-2.5 py-0.5 text-[10px] font-bold ${
                  totpConfigurado
                    ? 'bg-emerald-50 text-emerald-700'
                    : 'bg-amber-100 text-amber-900'
                }`}
              >
                {totpConfigurado ? 'Vinculado' : 'Pendiente en Perfil'}
              </span>
            </div>

            {totpConfigurado ? (
              <div>
                <p className="mb-2.5 text-xs text-gp-muted">
                  Ingresa el código temporal de 6 dígitos generado por tu aplicación{' '}
                  <strong>Google Authenticator</strong> para autorizar el cargo.
                </p>
                <input
                  type="text"
                  inputMode="numeric"
                  maxLength={6}
                  className={`input-field max-w-[230px] text-center font-mono text-lg font-extrabold tracking-[0.35em] ${
                    errors.codigoTotp ? 'input-field-error' : ''
                  }`}
                  value={codigoTotp}
                  onChange={(e) => {
                    const digits = e.target.value.replace(/\D/g, '').slice(0, 6);
                    setCodigoTotp(digits);
                    clearField('codigoTotp');
                  }}
                  placeholder="000000"
                />
                <FieldError message={errors.codigoTotp} />
              </div>
            ) : (
              <div className="space-y-3 rounded-xl border border-amber-200 bg-amber-50/80 p-3.5 text-xs text-amber-950">
                <div className="flex items-start gap-2.5">
                  <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                  <p className="leading-relaxed">
                    Aún no tienes configurado <strong>Google Authenticator</strong>. Para poder
                    comprar o pagar servicios debes activarlo dentro de <strong>Mi Perfil</strong>.
                  </p>
                </div>
                {onConfigureTwoFa && (
                  <button
                    type="button"
                    onClick={() => {
                      onClose();
                      onConfigureTwoFa();
                    }}
                    className="btn-primary text-xs"
                  >
                    <QrCode className="h-4 w-4" />
                    Ir a Mi Perfil y configurar Google Authenticator
                  </button>
                )}
              </div>
            )}
          </div>

          {/* Explicit Confirmation Checkbox */}
          <div>
            <label
              className={`flex cursor-pointer items-start gap-3 rounded-2xl border p-3.5 text-xs transition ${
                errors.confirmed
                  ? 'border-rose-400 bg-rose-50/30 text-gp-primary'
                  : confirmed
                  ? 'border-emerald-300 bg-emerald-50/50 text-gp-primary'
                  : 'border-gp-border bg-slate-50 text-gp-primary hover:bg-slate-100/70'
              }`}
            >
              <input
                type="checkbox"
                checked={confirmed}
                onChange={(e) => {
                  setConfirmed(e.target.checked);
                  clearField('confirmed');
                }}
                className="mt-0.5 h-4 w-4 rounded border-slate-300 text-gp-secondary focus:ring-gp-secondary"
              />
              <span className="leading-relaxed">
                Confirmo que verifiqué el proveedor, referencia e importe de esta operación y
                autorizo el cargo definitivo a mi cuenta.
              </span>
            </label>
            <FieldError message={errors.confirmed} />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2.5 border-t border-gp-border pt-4">
            <button
              type="button"
              disabled={submittingPayment}
              onClick={() => {
                setErrors({});
                setSummaryMsg(null);
                setPhase({ kind: 'captura' });
              }}
              className="btn-secondary"
            >
              <ArrowLeft className="h-4 w-4" />
              Modificar datos
            </button>
            <button
              type="button"
              disabled={
                submittingPayment ||
                phase.validacion.saldoSuficiente === false ||
                !totpConfigurado
              }
              onClick={() => void handleConfirmPayment(phase.validacion)}
              className="btn-primary bg-emerald-600 hover:bg-emerald-700"
            >
              {submittingPayment ? (
                <>
                  <Loader2 className="h-4 w-4 animate-spin" />
                  Procesando pago...
                </>
              ) : (
                <>
                  <CheckCircle2 className="h-4 w-4" />
                  Confirmar y pagar {formatMxn(phase.validacion.montoValidado)}
                </>
              )}
            </button>
          </div>
        </div>
      )}

      {/* PHASE 3A: SUCCESSFUL RECEIPT */}
      {phase.kind === 'exitoso' && (
        <div className="space-y-5">
          <div className="overflow-hidden rounded-3xl border border-emerald-200 bg-gradient-to-b from-emerald-50/90 via-white to-slate-50/80 shadow-sm">
            <div className="border-b border-dashed border-emerald-200 px-6 py-5 text-center">
              <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-emerald-100 text-emerald-700">
                <CheckCircle2 className="h-7 w-7" />
              </div>
              <h4 className="mt-2.5 text-lg font-extrabold text-emerald-950">
                ¡Pago Aplicado Exitosamente!
              </h4>
              <p className="mt-0.5 text-xs text-emerald-800">
                {phase.comprobante.mensaje || 'Operación autorizada exitosamente.'}
              </p>
              <p className="mt-3 font-display text-3xl font-extrabold tracking-tight text-gp-primary tabular-nums">
                {formatMxn(phase.comprobante.montoPagado)}
              </p>
            </div>

            <div className="space-y-2.5 px-6 py-5 text-xs sm:text-sm">
              <div className="flex items-center justify-between gap-2">
                <span className="text-gp-muted">Folio UPC</span>
                <CopyChip value={phase.comprobante.upc} toastTitle="UPC copiado" />
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-gp-muted">Autorización</span>
                <CopyChip
                  value={phase.comprobante.numAutorizacion}
                  toastTitle="Número de autorización copiado"
                />
              </div>
              {phase.comprobante.idTx && (
                <div className="flex items-center justify-between gap-2">
                  <span className="text-gp-muted">ID de operación</span>
                  <span className="font-mono text-gp-primary">{phase.comprobante.idTx}</span>
                </div>
              )}
              <div className="flex items-center justify-between gap-2">
                <span className="text-gp-muted">Servicio</span>
                <span className="text-right font-semibold text-gp-primary">
                  {phase.comprobante.servicio} · {phase.comprobante.producto}
                </span>
              </div>
              {(() => {
                const refOTelExito =
                  limpiarIdentificadorComodin(phase.comprobante.referencia) ||
                  limpiarIdentificadorComodin(phase.comprobante.telefono);
                if (!refOTelExito) return null;
                return (
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Referencia / Teléfono</span>
                    <span className="font-mono font-semibold text-gp-primary">{refOTelExito}</span>
                  </div>
                );
              })()}
              {(phase.comprobante.comision ?? 0) > 0 && (
                <div className="flex items-center justify-between gap-2">
                  <span className="text-gp-muted">Comisión</span>
                  <span className="font-mono text-gp-primary tabular-nums">
                    {formatMxn(phase.comprobante.comision)}
                  </span>
                </div>
              )}
              {phase.comprobante.pin && (
                <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2">
                  <span className="font-bold text-amber-900">PIN Digital</span>
                  <CopyChip value={phase.comprobante.pin} toastTitle="PIN digital copiado" />
                </div>
              )}
              <div className="flex items-center justify-between gap-2 border-t border-slate-200/80 pt-2.5">
                <span className="font-semibold text-gp-muted">Nuevo saldo disponible</span>
                <span className="font-mono font-bold text-emerald-700 tabular-nums">
                  {formatMxn(phase.comprobante.saldoDisponibleActual)}
                </span>
              </div>
              <div className="rounded-lg border-l-4 border-blue-500 bg-slate-50 p-3.5 text-xs leading-relaxed">
                <p className="mb-1 font-bold text-slate-800">Aclaraciones y Soporte:</p>
                <p className="text-slate-600">
                  {resolverLeyendaComprobante(
                    phase.comprobante.legend ?? producto.legend,
                    phase.comprobante.servicio ?? producto.servicio,
                    true
                  )}
                </p>
              </div>
            </div>
          </div>

          {/* Email Receipt Resend */}
          <form
            noValidate
            onSubmit={(e) => void handleReenviarComprobante(e, phase.comprobante)}
            className="rounded-2xl border border-gp-border bg-slate-50/50 px-4 py-3"
          >
            <div className="flex flex-col items-start justify-between gap-2.5 sm:flex-row sm:items-center">
              <p className="text-xs text-slate-600">
                ¿Necesitas otra copia? Te la enviamos a{' '}
                <span className="font-medium text-gp-primary">{correoSesion}</span>
              </p>
              <button type="submit" disabled={sendingEmail || !correoSesion} className="btn-secondary shrink-0 text-xs">
                {sendingEmail ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Mail className="h-3.5 w-3.5 text-gp-secondary" />
                )}
                Reenviar comprobante
              </button>
            </div>
            <FieldError message={emailDestError} />
            {emailSentMsg && (
              <p className="mt-2 flex items-center gap-1.5 text-xs font-medium text-emerald-700">
                <CheckCircle2 className="h-3.5 w-3.5" />
                <span>{emailSentMsg}</span>
              </p>
            )}
          </form>

          <div className="flex flex-wrap items-center justify-between gap-2">
            <button
              type="button"
              onClick={() => window.print()}
              className="btn-secondary text-xs"
            >
              <Printer className="h-4 w-4" />
              Imprimir comprobante
            </button>
            <button type="button" onClick={onClose} className="btn-primary">
              Finalizar
            </button>
          </div>
        </div>
      )}

      {/* PHASE 3B: PENDING RECONCILIATION */}
      {phase.kind === 'pendiente' && (
        <div className="space-y-4">
          <div className="rounded-2xl border border-amber-200 bg-amber-50 p-5 text-center">
            <Clock className="mx-auto h-10 w-10 text-amber-600" />
            <h4 className="mt-2 text-lg font-bold text-amber-950">
              Operación en Verificación Automática
            </h4>
            <p className="mt-1 text-xs leading-relaxed text-amber-800">{phase.mensaje}</p>
          </div>

          <div className="rounded-2xl border border-gp-border bg-slate-50 p-4 text-sm">
            <div className="flex items-center justify-between py-1">
              <span className="text-xs text-gp-muted">Estado actual</span>
              <StatusBadge estatus={liveStatus?.estatus ?? 'PENDIENTE_CONCILIACION'} />
            </div>
            {phase.upc && (
              <div className="mt-2 flex items-center justify-between border-t border-slate-200/70 pt-2">
                <span className="text-xs text-gp-muted">Código UPC de seguimiento</span>
                <CopyChip value={phase.upc} toastTitle="UPC de seguimiento copiado" />
              </div>
            )}
            {liveStatus && (
              <div className="mt-3 space-y-1 border-t border-gp-border pt-3 text-xs">
                <p className="font-semibold text-gp-primary">{liveStatus.mensaje}</p>
                {liveStatus.numAutorizacion && (
                  <p className="font-mono">Autorización: {liveStatus.numAutorizacion}</p>
                )}
                <p className="text-gp-muted">
                  Actualizado: {formatFecha(liveStatus.fechaActualizacion)}
                </p>
              </div>
            )}
          </div>

          <div className="flex flex-wrap justify-between gap-2 pt-2">
            {phase.upc && (
              <button
                type="button"
                disabled={checkingLive}
                onClick={() => void handleConsultarEstatusVivo(phase.upc!)}
                className="btn-secondary"
              >
                <RefreshCw className={`h-4 w-4 ${checkingLive ? 'animate-spin' : ''}`} />
                Consultar estatus en vivo
              </button>
            )}
            <button type="button" onClick={onClose} className="btn-primary ml-auto">
              Entendido
            </button>
          </div>
        </div>
      )}

      {/* PHASE 3C: REJECTED OUTCOME (FAILED PAYMENT TICKET WITH UPC & GESTOPAGO -1) */}
      {phase.kind === 'rechazado' &&
        (() => {
          const apiEx = phase.error instanceof ApiException ? phase.error : null;
          const rawComp = apiEx?.comprobante as unknown as PagoServicioResponseDto | undefined;
          const codigoResp = rawComp?.codigo || apiEx?.codigoGestoPago || '-1';
          const montoIntentado =
            rawComp?.montoPagado ?? (StrictDecimal.tryParse(montoStr)?.asNumber ?? producto.precio ?? 0);
          const upcRechazo = rawComp?.upc || apiEx?.upcPendiente;
          const respuestaPago = sintetizarRespuestaProveedor(
            codigoResp,
            rawComp?.detalleProveedor ||
              (phase.error instanceof Error
                ? phase.error.message
                : 'Código -1 (GestoPago): Operación rechazada por la pasarela del proveedor.')
          );
          const leyendaFallida = resolverLeyendaComprobante(
            rawComp?.legend ?? producto.legend,
            rawComp?.servicio ?? producto.servicio,
            false
          );
          const ticketFallidoDto: PagoServicioResponseDto = {
            exitoso: false,
            codigo: codigoResp,
            mensaje: rawComp?.mensaje || `Ticket de Pago Fallido (Código ${codigoResp})`,
            detalleProveedor: respuestaPago,
            numAutorizacion: rawComp?.numAutorizacion || 'NO AUTORIZADO',
            idTx: rawComp?.idTx,
            upc: upcRechazo,
            numCuenta: rawComp?.numCuenta ?? cuentaActiva?.numeroCuenta,
            idServicio: rawComp?.idServicio ?? producto.idServicio,
            servicio: rawComp?.servicio ?? producto.servicio,
            idProducto: rawComp?.idProducto ?? producto.idProducto,
            producto: rawComp?.producto ?? producto.producto,
            telefono:
              limpiarIdentificadorComodin(rawComp?.telefono) || telefono.trim() || undefined,
            referencia:
              limpiarIdentificadorComodin(rawComp?.referencia) || referencia.trim() || undefined,
            montoPagado: montoIntentado,
            saldoDisponibleActual: rawComp?.saldoDisponibleActual ?? disponible,
            legend: leyendaFallida,
            horaLocal: rawComp?.horaLocal,
            fechaProveedor: rawComp?.fechaProveedor,
            urlLogo: rawComp?.urlLogo ?? producto.urlLogo ?? undefined,
            emailEnviado: rawComp?.emailEnviado,
          };

          return (
            <div className="space-y-5">
              <div className="overflow-hidden rounded-3xl border border-rose-200 bg-gradient-to-b from-rose-50/90 via-white to-slate-50/80 shadow-sm">
                <div className="border-b border-dashed border-rose-200 px-6 py-5 text-center">
                  <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-rose-100 text-rose-700">
                    <XCircle className="h-7 w-7" />
                  </div>
                  <h4 className="mt-2.5 text-lg font-extrabold text-rose-950">
                    Ticket de Pago Fallido
                  </h4>
                  <p className="mt-3 font-display text-3xl font-extrabold tracking-tight text-rose-900 tabular-nums">
                    {formatMxn(montoIntentado)}
                  </p>
                  <p className="mt-1 text-[11px] font-semibold text-emerald-700">
                    Sin cargo aplicado · Retención liberada inmediatamente
                  </p>
                </div>

                <div className="space-y-2.5 px-6 py-5 text-xs sm:text-sm">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Folio UPC</span>
                    {upcRechazo ? (
                      <CopyChip value={upcRechazo} toastTitle="UPC de ticket fallido copiado" />
                    ) : (
                      <span className="font-mono text-gp-muted">No asignado</span>
                    )}
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Estatus de autorización</span>
                    <span className="rounded-lg bg-rose-100 px-2.5 py-0.5 font-mono text-xs font-extrabold text-rose-900">
                      NO AUTORIZADO
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Código de respuesta GestoPago</span>
                    <span className="font-mono font-bold text-gp-primary">{codigoResp}</span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Servicio / Producto</span>
                    <span className="text-right font-semibold text-gp-primary">
                      {ticketFallidoDto.servicio} · {ticketFallidoDto.producto}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Cuenta (sin afectación)</span>
                    <span className="font-mono text-gp-primary">
                      {maskCuenta(ticketFallidoDto.numCuenta)}
                    </span>
                  </div>
                  {(() => {
                    const refOTelFallo =
                      limpiarIdentificadorComodin(ticketFallidoDto.referencia) ||
                      limpiarIdentificadorComodin(ticketFallidoDto.telefono);
                    if (!refOTelFallo) return null;
                    return (
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-gp-muted">Referencia / Teléfono</span>
                        <span className="font-mono font-semibold text-gp-primary">
                          {refOTelFallo}
                        </span>
                      </div>
                    );
                  })()}
                  <div className="rounded-xl border border-rose-200/80 bg-rose-50/60 p-3 text-xs">
                    <span className="block text-[10px] font-bold uppercase tracking-wider text-rose-800">
                      Detalle del Proveedor GestoPago
                    </span>
                    <span className="mt-0.5 block font-medium text-rose-950">{respuestaPago}</span>
                  </div>
                  <div className="flex items-center justify-between gap-2 border-t border-slate-200/80 pt-2.5">
                    <span className="font-semibold text-gp-muted">Saldo disponible intacto</span>
                    <span className="font-mono font-bold text-emerald-700 tabular-nums">
                      {formatMxn(ticketFallidoDto.saldoDisponibleActual)}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-gp-muted">Ticket enviado por correo</span>
                    <span className="font-semibold text-gp-primary">
                      {ticketFallidoDto.emailEnviado
                        ? 'Enviado a tu correo'
                        : 'Disponible para envío'}
                    </span>
                  </div>
                  <div className="rounded-lg border-l-4 border-blue-500 bg-slate-50 p-3.5 text-xs leading-relaxed">
                    <p className="mb-1 font-bold text-slate-800">Aclaraciones y Soporte:</p>
                    <p className="text-slate-600">{leyendaFallida}</p>
                  </div>
                </div>
              </div>

              {/* Resend Failed Ticket by Email */}
              <form
                noValidate
                onSubmit={(e) => void handleReenviarComprobante(e, ticketFallidoDto, false)}
                className="rounded-2xl border border-gp-border bg-slate-50/50 px-4 py-3"
              >
                <div className="flex flex-col items-start justify-between gap-2.5 sm:flex-row sm:items-center">
                  <p className="text-xs text-slate-600">
                    ¿Deseas recibir este comprobante? Se enviará a{' '}
                    <span className="font-medium text-gp-primary">{correoSesion}</span>
                  </p>
                  <button
                    type="submit"
                    disabled={sendingEmail || !correoSesion}
                    className="btn-secondary shrink-0 text-xs"
                  >
                    {sendingEmail ? (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <Mail className="h-3.5 w-3.5 text-rose-600" />
                    )}
                    Enviar copia
                  </button>
                </div>
                <FieldError message={emailDestError} />
                {emailSentMsg && (
                  <p className="mt-2 flex items-center gap-1.5 text-xs font-medium text-emerald-700">
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    <span>{emailSentMsg}</span>
                  </p>
                )}
              </form>

              <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                <div className="flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={() => setPhase({ kind: 'captura' })}
                    className="btn-secondary text-xs"
                  >
                    <ArrowLeft className="h-4 w-4" />
                    Intentar de nuevo
                  </button>
                  <button
                    type="button"
                    onClick={() => window.print()}
                    className="btn-secondary text-xs"
                  >
                    <Printer className="h-4 w-4" />
                    Imprimir ticket
                  </button>
                </div>
                <button type="button" onClick={onClose} className="btn-primary">
                  Cerrar
                </button>
              </div>
            </div>
          );
        })()}
    </ModalShell>
  );
};
