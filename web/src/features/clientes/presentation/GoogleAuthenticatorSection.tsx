import React, { useEffect, useState } from 'react';
import {
  CheckCircle2,
  Eye,
  EyeOff,
  KeyRound,
  Loader2,
  Lock,
  QrCode,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Smartphone,
  Trash2,
} from 'lucide-react';
import { useToast } from '../../../core/components/ToastContext';
import { CopyChip, ErrorBanner, FieldError } from '../../../core/components/UiPrimitives';
import { useSession } from '../../../core/session/SessionContext';
import { formatFecha } from '../../../core/utils/formatters';
import { authRepository, TotpConfigResponseDto } from '../../auth/data/authRepository';

interface GoogleAuthenticatorSectionProps {
  compact?: boolean;
  autoStartSetup?: boolean;
  onAutoStartConsumed?: () => void;
}

type SetupStage = 'idle' | 'password_prompt' | 'qr_verify' | 'disable_prompt';

export const GoogleAuthenticatorSection: React.FC<GoogleAuthenticatorSectionProps> = ({
  compact = false,
  autoStartSetup = false,
  onAutoStartConsumed,
}) => {
  const { cliente, sesion, refreshPerfilYSaldo } = useSession();
  const { notify } = useToast();

  const [stage, setStage] = useState<SetupStage>('idle');
  const [statusData, setStatusData] = useState<TotpConfigResponseDto | null>(null);
  const [setupData, setSetupData] = useState<TotpConfigResponseDto | null>(null);

  const [passwordActual, setPasswordActual] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [codigoTotp, setCodigoTotp] = useState('');

  const [fieldError, setFieldError] = useState<string | null>(null);
  const [apiError, setApiError] = useState<unknown>(null);
  const [loading, setLoading] = useState(false);

  const isTotpActive = Boolean(
    statusData?.totpActivo ?? cliente?.totpActivo ?? sesion?.totpActivo
  );

  useEffect(() => {
    let active = true;
    authRepository
      .consultarEstadoTotp()
      .then((res) => {
        if (active) setStatusData(res);
      })
      .catch(() => {
        // Non-blocking status sync
      });
    return () => {
      active = false;
    };
  }, [cliente?.totpActivo]);

  useEffect(() => {
    if (autoStartSetup) {
      setStage('password_prompt');
      setPasswordActual('');
      setCodigoTotp('');
      setFieldError(null);
      setApiError(null);
      onAutoStartConsumed?.();
    }
  }, [autoStartSetup, onAutoStartConsumed]);

  const resetForm = () => {
    setStage('idle');
    setSetupData(null);
    setPasswordActual('');
    setShowPassword(false);
    setCodigoTotp('');
    setFieldError(null);
    setApiError(null);
  };

  const handleGenerateQr = async () => {
    setApiError(null);
    if (!passwordActual.trim()) {
      setFieldError('Ingresa tu contraseña actual para configurar Google Authenticator.');
      return;
    }
    setFieldError(null);
    setLoading(true);
    try {
      const res = await authRepository.generarTotp(passwordActual);
      setSetupData(res);
      setCodigoTotp('');
      setStage('qr_verify');
    } catch (err) {
      setApiError(err);
    } finally {
      setLoading(false);
    }
  };

  const handleActivateTotp = async () => {
    setApiError(null);
    const cleanCode = codigoTotp.replace(/\D/g, '');
    if (cleanCode.length !== 6) {
      setFieldError('Ingresa exactamente los 6 dígitos que muestra Google Authenticator.');
      return;
    }
    setFieldError(null);
    setLoading(true);
    try {
      const res = await authRepository.activarTotp(cleanCode);
      setStatusData(res);
      await refreshPerfilYSaldo();
      notify({
        title: 'Google Authenticator activado',
        description: 'Tu 2FA quedó configurado. Ya puedes autorizar tus compras y pagos.',
        variant: 'success',
      });
      resetForm();
    } catch (err) {
      setApiError(err);
    } finally {
      setLoading(false);
    }
  };

  const handleDisableTotp = async () => {
    setApiError(null);
    if (!passwordActual.trim()) {
      setFieldError('Ingresa tu contraseña actual para confirmar la desactivación.');
      return;
    }
    const cleanCode = codigoTotp.replace(/\D/g, '');
    if (cleanCode.length > 0 && cleanCode.length !== 6) {
      setFieldError('El código de Google Authenticator debe tener 6 dígitos.');
      return;
    }
    setFieldError(null);
    setLoading(true);
    try {
      const res = await authRepository.desactivarTotp(
        passwordActual,
        cleanCode.length === 6 ? cleanCode : undefined
      );
      setStatusData(res);
      await refreshPerfilYSaldo();
      notify({
        title: 'Google Authenticator desactivado',
        description: 'Configúralo nuevamente en tu perfil cuando desees realizar compras.',
        variant: 'info',
      });
      resetForm();
    } catch (err) {
      setApiError(err);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div
      className={
        compact
          ? 'rounded-2xl border border-slate-200/90 bg-white p-4'
          : 'card-surface space-y-4 p-5 sm:p-6'
      }
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-start gap-3">
          <div
            className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl ${
              isTotpActive
                ? 'bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-200'
                : 'bg-amber-50 text-amber-700 ring-1 ring-inset ring-amber-200'
            }`}
          >
            {isTotpActive ? (
              <ShieldCheck className="h-5 w-5" />
            ) : (
              <ShieldAlert className="h-5 w-5" />
            )}
          </div>
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h3 className="text-sm font-extrabold text-gp-primary sm:text-base">
                Google Authenticator (2FA para Compras)
              </h3>
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                  isTotpActive
                    ? 'border border-emerald-200 bg-emerald-50 text-emerald-800'
                    : 'border border-amber-200 bg-amber-50 text-amber-900'
                }`}
              >
                {isTotpActive ? 'Activo · Listo para comprar' : 'Requerido para comprar'}
              </span>
            </div>
            <p className="mt-1 text-xs leading-relaxed text-gp-muted">
              {isTotpActive
                ? 'Tus compras y pagos de servicios están protegidos exclusivamente con códigos temporales de 6 dígitos de Google Authenticator.'
                : 'Para poder comprar o pagar servicios debes vincular Google Authenticator en tu perfil escaneando tu código QR personal.'}
            </p>
            {isTotpActive && statusData?.fechaActivacion && (
              <p className="mt-1 text-[11px] font-medium text-emerald-700">
                Vinculado el {formatFecha(statusData.fechaActivacion)}
              </p>
            )}
          </div>
        </div>

        {stage === 'idle' && (
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => {
                setStage('password_prompt');
                setPasswordActual('');
                setCodigoTotp('');
                setFieldError(null);
                setApiError(null);
              }}
              className="btn-primary text-xs"
            >
              {isTotpActive ? (
                <>
                  <RefreshCw className="h-3.5 w-3.5" />
                  Editar / Reconfigurar QR
                </>
              ) : (
                <>
                  <QrCode className="h-4 w-4" />
                  Configurar Google Authenticator
                </>
              )}
            </button>
            {isTotpActive && (
              <button
                type="button"
                onClick={() => {
                  setStage('disable_prompt');
                  setPasswordActual('');
                  setCodigoTotp('');
                  setFieldError(null);
                  setApiError(null);
                }}
                className="btn-danger-soft text-xs"
              >
                <Trash2 className="h-3.5 w-3.5" />
                Desactivar
              </button>
            )}
          </div>
        )}
      </div>

      {stage !== 'idle' && (
        <div className="mt-4 space-y-4 border-t border-slate-100 pt-4">
          <ErrorBanner error={apiError} onDismiss={() => setApiError(null)} />

          {stage === 'password_prompt' && (
            <div className="space-y-3 rounded-2xl border border-sky-100 bg-sky-50/50 p-4">
              <div className="flex items-center gap-2 text-xs font-bold text-gp-primary">
                <Lock className="h-4 w-4 text-gp-secondary" />
                <span>Paso 1 de 2 · Confirma tu contraseña para generar tu código QR</span>
              </div>
              <p className="text-xs text-gp-muted">
                Por seguridad bancaria, verifica tu contraseña actual antes de crear o reemplazar tu
                llave de Google Authenticator.
              </p>
              <div className="relative max-w-md">
                <input
                  type={showPassword ? 'text' : 'password'}
                  className={`input-field pr-10 text-sm ${fieldError ? 'input-field-error' : ''}`}
                  value={passwordActual}
                  onChange={(e) => {
                    setPasswordActual(e.target.value);
                    if (fieldError) setFieldError(null);
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      void handleGenerateQr();
                    }
                  }}
                  placeholder="Contraseña actual de tu cuenta"
                />
                <button
                  type="button"
                  onClick={() => setShowPassword((p) => !p)}
                  className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-lg p-1 text-gp-muted hover:bg-slate-100"
                  aria-label="Mostrar u ocultar contraseña"
                >
                  {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                </button>
              </div>
              <FieldError message={fieldError} />
              <div className="flex flex-wrap items-center gap-2 pt-1">
                <button
                  type="button"
                  disabled={loading}
                  onClick={resetForm}
                  className="btn-secondary text-xs"
                >
                  Cancelar
                </button>
                <button
                  type="button"
                  disabled={loading}
                  onClick={() => void handleGenerateQr()}
                  className="btn-primary text-xs"
                >
                  {loading ? (
                    <Loader2 className="h-4 w-4 animate-spin" />
                  ) : (
                    <QrCode className="h-4 w-4" />
                  )}
                  Generar código QR
                </button>
              </div>
            </div>
          )}

          {stage === 'qr_verify' && setupData && (
            <div className="space-y-4 rounded-2xl border border-emerald-200/80 bg-gradient-to-b from-emerald-50/40 to-white p-4 sm:p-5">
              <div className="flex items-center gap-2 text-xs font-bold text-emerald-950">
                <Smartphone className="h-4 w-4 text-emerald-600" />
                <span>Paso 2 de 2 · Escanea con Google Authenticator y valida los 6 dígitos</span>
              </div>

              <div className="grid items-center gap-5 md:grid-cols-12">
                <div className="flex flex-col items-center justify-center rounded-2xl border border-slate-200 bg-white p-3 shadow-sm md:col-span-5">
                  {setupData.qrDataUri ? (
                    <img
                      src={setupData.qrDataUri}
                      alt="Código QR para Google Authenticator"
                      className="h-48 w-48 object-contain"
                    />
                  ) : (
                    <div className="flex h-48 w-48 items-center justify-center text-xs text-gp-muted">
                      QR generado
                    </div>
                  )}
                  <span className="mt-2 text-[11px] font-semibold text-gp-muted">
                    {setupData.issuer || 'GestoPagos'} · {setupData.cuenta}
                  </span>
                </div>

                <div className="space-y-3 md:col-span-7">
                  <ol className="list-inside list-decimal space-y-1.5 text-xs text-slate-700">
                    <li>
                      Abre la app <strong>Google Authenticator</strong> en tu teléfono.
                    </li>
                    <li>
                      Toca el botón <strong>+</strong> y elige <strong>Escanear código QR</strong>{' '}
                      (o ingresa la clave manual).
                    </li>
                    <li>
                      Escribe abajo el código de <strong>6 dígitos</strong> generado para activar
                      tus compras.
                    </li>
                  </ol>

                  {setupData.secret && (
                    <div className="rounded-xl border border-slate-200 bg-slate-50 p-3 text-xs">
                      <span className="mb-1 flex items-center gap-1.5 font-semibold text-gp-muted">
                        <KeyRound className="h-3.5 w-3.5 text-gp-secondary" />
                        Clave de configuración manual:
                      </span>
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <code className="font-mono text-xs font-bold tracking-wider text-gp-primary">
                          {setupData.secretFormateado || setupData.secret}
                        </code>
                        <CopyChip
                          value={setupData.secret}
                          toastTitle="Clave secreta copiada para Google Authenticator"
                        />
                      </div>
                    </div>
                  )}

                  <div>
                    <label className="input-label">
                      Código de verificación (6 dígitos) <span className="text-rose-500">*</span>
                    </label>
                    <input
                      type="text"
                      inputMode="numeric"
                      maxLength={6}
                      autoFocus
                      className={`input-field max-w-[220px] text-center font-mono text-lg font-extrabold tracking-[0.35em] ${
                        fieldError ? 'input-field-error' : ''
                      }`}
                      value={codigoTotp}
                      onChange={(e) => {
                        const digits = e.target.value.replace(/\D/g, '').slice(0, 6);
                        setCodigoTotp(digits);
                        if (fieldError) setFieldError(null);
                      }}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          void handleActivateTotp();
                        }
                      }}
                      placeholder="000000"
                    />
                    <FieldError message={fieldError} />
                  </div>

                  <div className="flex flex-wrap items-center gap-2 pt-1">
                    <button
                      type="button"
                      disabled={loading}
                      onClick={resetForm}
                      className="btn-secondary text-xs"
                    >
                      Cancelar
                    </button>
                    <button
                      type="button"
                      disabled={loading}
                      onClick={() => void handleActivateTotp()}
                      className="btn-primary bg-emerald-600 text-xs hover:bg-emerald-700"
                    >
                      {loading ? (
                        <Loader2 className="h-4 w-4 animate-spin" />
                      ) : (
                        <CheckCircle2 className="h-4 w-4" />
                      )}
                      Verificar y activar 2FA
                    </button>
                  </div>
                </div>
              </div>
            </div>
          )}

          {stage === 'disable_prompt' && (
            <div className="space-y-3 rounded-2xl border border-rose-200 bg-rose-50/50 p-4">
              <p className="text-xs font-bold text-rose-950">
                Desactivar Google Authenticator en tu perfil
              </p>
              <p className="text-xs text-rose-800">
                Si desactivas Google Authenticator no podrás autorizar compras ni pagos hasta que lo
                configures nuevamente.
              </p>
              <div className="grid gap-3 sm:grid-cols-2">
                <div>
                  <label className="input-label">
                    Contraseña actual <span className="text-rose-500">*</span>
                  </label>
                  <input
                    type="password"
                    className="input-field text-sm"
                    value={passwordActual}
                    onChange={(e) => {
                      setPasswordActual(e.target.value);
                      if (fieldError) setFieldError(null);
                    }}
                    placeholder="Contraseña de tu cuenta"
                  />
                </div>
                <div>
                  <label className="input-label">
                    Código Google Authenticator{' '}
                    <span className="font-normal text-slate-400">(opcional, 6 dígitos)</span>
                  </label>
                  <input
                    type="text"
                    inputMode="numeric"
                    maxLength={6}
                    className="input-field font-mono tracking-widest"
                    value={codigoTotp}
                    onChange={(e) => {
                      setCodigoTotp(e.target.value.replace(/\D/g, '').slice(0, 6));
                      if (fieldError) setFieldError(null);
                    }}
                    placeholder="000000"
                  />
                </div>
              </div>
              <FieldError message={fieldError} />
              <div className="flex flex-wrap items-center gap-2 pt-1">
                <button
                  type="button"
                  disabled={loading}
                  onClick={resetForm}
                  className="btn-secondary text-xs"
                >
                  Conservar activo
                </button>
                <button
                  type="button"
                  disabled={loading}
                  onClick={() => void handleDisableTotp()}
                  className="btn-danger-soft text-xs"
                >
                  {loading ? (
                    <Loader2 className="h-4 w-4 animate-spin" />
                  ) : (
                    <Trash2 className="h-3.5 w-3.5" />
                  )}
                  Confirmar desactivación
                </button>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
