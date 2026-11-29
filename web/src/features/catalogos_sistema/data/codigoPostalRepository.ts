import { apiClient } from '../../../core/network/apiClient';

export interface CodigoPostalInfoDto {
  codigoPostal: string;
  estado: string;
  municipio: string;
  pais: string;
  colonias: string[];
}

export const codigoPostalRepository = {
  async consultarPorCp(cp: string): Promise<CodigoPostalInfoDto> {
    const clean = cp.replace(/\D/g, '').trim();
    const res = await apiClient.get<CodigoPostalInfoDto>(
      `/catalogos/codigos-postales/${encodeURIComponent(clean)}`
    );
    return {
      codigoPostal: res.data?.codigoPostal ?? clean,
      estado: res.data?.estado ?? '',
      municipio: res.data?.municipio ?? '',
      pais: res.data?.pais ?? 'México',
      colonias: Array.isArray(res.data?.colonias) ? res.data.colonias : [],
    };
  },
};
