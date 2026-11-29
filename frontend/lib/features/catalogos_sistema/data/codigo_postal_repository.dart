import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gestopago_app/core/network/dio_client.dart';

class CodigoPostalInfoDto {
  const CodigoPostalInfoDto({
    required this.codigoPostal,
    required this.estado,
    required this.municipio,
    required this.pais,
    required this.colonias,
  });

  final String codigoPostal;
  final String estado;
  final String municipio;
  final String pais;
  final List<String> colonias;

  factory CodigoPostalInfoDto.fromJson(Map<String, dynamic> json) {
    final rawColonias = json['colonias'];
    final colonias = rawColonias is List
        ? rawColonias
            .map((e) => e?.toString().trim() ?? '')
            .where((s) => s.isNotEmpty)
            .toList()
        : const <String>[];
    return CodigoPostalInfoDto(
      codigoPostal: json['codigoPostal']?.toString() ?? '',
      estado: json['estado']?.toString() ?? '',
      municipio: json['municipio']?.toString() ?? '',
      pais: json['pais']?.toString().isNotEmpty == true
          ? json['pais'].toString()
          : 'México',
      colonias: colonias,
    );
  }
}

class CodigoPostalRepository {
  CodigoPostalRepository(this._api);

  final ApiClient _api;

  Future<CodigoPostalInfoDto> consultarPorCp(String cp) async {
    final clean = cp.replaceAll(RegExp(r'\D'), '').trim();
    final res = await _api.get('/catalogos/codigos-postales/$clean');
    return CodigoPostalInfoDto.fromJson(
      Map<String, dynamic>.from(res.data as Map),
    );
  }
}

final codigoPostalRepositoryProvider = Provider<CodigoPostalRepository>(
  (ref) => CodigoPostalRepository(ref.watch(apiClientProvider)),
);
