export function formatMxn(amount?: number | null): string {
  const value = typeof amount === 'number' && Number.isFinite(amount) ? amount : 0;
  const formatted = new Intl.NumberFormat('es-MX', {
    style: 'currency',
    currency: 'MXN',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(value);
  return `${formatted} MXN`;
}

export function maskCuenta(numCuenta?: string | null): string {
  if (!numCuenta || numCuenta.trim().length < 4) return '****';
  const clean = numCuenta.trim();
  return `**** **** **** ${clean.slice(-4)}`;
}

export function formatFecha(raw?: string | null): string {
  if (!raw || !raw.trim()) return 'Sin fecha';
  const date = new Date(raw.trim());
  if (Number.isNaN(date.getTime())) return raw.trim();
  return new Intl.DateTimeFormat('es-MX', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date);
}

export function formatCountdown(totalSeconds: number): string {
  const safe = Math.max(0, totalSeconds);
  const mins = String(Math.floor(safe / 60)).padStart(2, '0');
  const secs = String(safe % 60).padStart(2, '0');
  return `${mins}:${secs}`;
}

export function sintetizarRespuestaProveedor(
  codigoRaw?: string | null,
  textoRaw?: string | null
): string {
  const cod = (codigoRaw ?? '').trim() || '-1';
  const limpio = (textoRaw ?? '').replace(/\b(?:\d{1,3}\.){3}\d{1,3}\b/g, '[IP_OCULTA]').trim();
  const lower = limpio.toLowerCase();

  if (
    lower.includes('validips') ||
    lower.includes('validationcompleted') ||
    lower.includes('codigodispositivo') ||
    lower.includes('ip origen') ||
    (lower.includes('isvalid=false') && cod !== '02')
  ) {
    const etiqueta = cod === '-1' ? '-1' : `${cod} / -1`;
    return `Código ${etiqueta} (GestoPago): Origen de conexión pendiente de registro ante el proveedor.`;
  }

  switch (cod) {
    case '-1':
      return 'Código -1 (GestoPago): Operación rechazada por la pasarela del proveedor.';
    case '02':
      return 'Código 02 (GestoPago): Referencia o teléfono inválido para el servicio.';
    case '03':
      return 'Código 03 (GestoPago): Servicio temporalmente no disponible en el proveedor.';
    case '04':
      return 'Código 04 (GestoPago): Importe fuera del rango permitido.';
    case '05':
      return 'Código 05 (GestoPago): Sin disponibilidad operativa en el proveedor.';
    case '06':
      return 'Código 06 (GestoPago): Esta referencia ya fue pagada anteriormente.';
    case '09':
      return 'Código 09 (GestoPago): Convenio no habilitado en el proveedor.';
    case '55':
      return lower.includes('referencia')
        ? 'Código 55 (GestoPago): La referencia ingresada no es válida para este servicio.'
        : 'Código 55 / -1 (GestoPago): Origen de conexión pendiente de registro ante el proveedor.';
    default:
      if (
        !limpio ||
        limpio.includes('{') ||
        limpio.includes('[IP_OCULTA]') ||
        lower.includes('iddistribuidor') ||
        limpio.length > 140
      ) {
        return `Código ${cod} (GestoPago): Operación rechazada por el proveedor.`;
      }
      return limpio;
  }
}

export function limpiarIdentificadorComodin(raw?: string | null): string {
  if (!raw) return '';
  const clean = raw.trim();
  if (!clean || clean === '0' || clean === '#1111111111' || clean === '1111111111') {
    return '';
  }
  return clean;
}

export function resolverLeyendaComprobante(
  legend?: string | null,
  servicio?: string | null,
  exitoso = true
): string {
  if (legend && legend.trim().length > 0) {
    return legend.trim();
  }
  const cleanServicio = servicio && servicio.trim().length > 0 ? servicio.trim() : 'tu servicio';
  if (exitoso) {
    return `Gracias por tu pago de ${cleanServicio}, para cualquier duda o aclaración con tu operación por favor llama al 55 5727 0000 y proporciona el Número de Autorización de tu operación. Conserva tu comprobante de pago.`;
  }
  return `Para cualquier duda o aclaración con esta operación de ${cleanServicio}, por favor llama al 55 5727 0000 y proporciona el Folio UPC de seguimiento. Conserva este comprobante.`;
}
