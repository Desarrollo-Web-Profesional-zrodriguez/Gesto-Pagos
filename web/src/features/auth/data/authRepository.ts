import { apiClient } from '../../../core/network/apiClient';

export interface LoginRequestDto {
  username: string;
  password?: string;
  biometricoFacialEmbedding?: string;
}

export interface LoginResponseDto {
  tokenSesion: string;
  activa?: boolean;
  tipoToken?: string;
  fechaInicio?: string;
  fechaExpiracion?: string;
  minutosInactividadMaximos?: number;
  idUsuario?: number;
  idCliente?: number;
  username: string;
  nombreCliente?: string;
  biometriaFacialActiva?: boolean;
  totpActivo?: boolean;
  mensaje?: string;
}

export interface TotpConfigResponseDto {
  totpActivo: boolean;
  issuer?: string;
  cuenta?: string;
  secret?: string;
  secretFormateado?: string;
  otpauthUri?: string;
  qrDataUri?: string;
  fechaActivacion?: string;
  mensaje?: string;
}

export interface ValidarSesionResponseDto {
  valida: boolean;
  username?: string;
  curp?: string;
  mensaje: string;
}

export interface LogoutResponseDto {
  mensaje: string;
}

export const authRepository = {
  async login(request: LoginRequestDto): Promise<LoginResponseDto> {
    const payload: Record<string, unknown> = {
      username: request.username.trim().toLowerCase(),
    };
    if (request.password && request.password.trim().length > 0) {
      payload.password = request.password;
    }
    if (request.biometricoFacialEmbedding && request.biometricoFacialEmbedding.trim().length > 0) {
      payload.biometricoFacialEmbedding = request.biometricoFacialEmbedding.trim();
    }
    const res = await apiClient.post<LoginResponseDto>('/auth/login', payload);
    return res.data;
  },

  async validarSesion(tokenOverride?: string): Promise<ValidarSesionResponseDto> {
    const res = await apiClient.get<ValidarSesionResponseDto>(
      '/auth/validar-sesion',
      tokenOverride ? { headers: { Authorization: `Bearer ${tokenOverride}` } } : undefined
    );
    return res.data;
  },

  async logout(tokenOverride?: string): Promise<LogoutResponseDto> {
    const res = await apiClient.post<LogoutResponseDto>(
      '/auth/logout',
      {},
      tokenOverride ? { headers: { Authorization: `Bearer ${tokenOverride}` } } : undefined
    );
    return res.data;
  },

  async consultarEstadoTotp(): Promise<TotpConfigResponseDto> {
    const res = await apiClient.get<TotpConfigResponseDto>('/auth/2fa/totp/estado');
    return res.data;
  },

  async generarTotp(passwordActual: string): Promise<TotpConfigResponseDto> {
    const res = await apiClient.post<TotpConfigResponseDto>('/auth/2fa/totp/generar', {
      passwordActual,
    });
    return res.data;
  },

  async activarTotp(codigoTotp: string): Promise<TotpConfigResponseDto> {
    const res = await apiClient.post<TotpConfigResponseDto>('/auth/2fa/totp/activar', {
      codigoTotp: codigoTotp.replace(/\D/g, ''),
    });
    return res.data;
  },

  async desactivarTotp(passwordActual: string, codigoTotp?: string): Promise<TotpConfigResponseDto> {
    const payload: Record<string, unknown> = { passwordActual };
    if (codigoTotp && codigoTotp.trim().length > 0) {
      payload.codigoTotp = codigoTotp.replace(/\D/g, '');
    }
    const res = await apiClient.post<TotpConfigResponseDto>('/auth/2fa/totp/desactivar', payload);
    return res.data;
  },
};
