import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gestopago_app/core/network/dio_client.dart';

class LoginResponseDto {
  const LoginResponseDto({
    required this.tokenSesion,
    required this.activa,
    required this.tipoToken,
    this.fechaInicio,
    this.fechaExpiracion,
    this.minutosInactividadMaximos = 5,
    this.idUsuario,
    this.idCliente,
    required this.username,
    required this.nombreCliente,
    this.biometriaFacialActiva = false,
    this.totpActivo = false,
    this.mensaje,
  });

  final String tokenSesion;
  final bool activa;
  final String tipoToken;
  final String? fechaInicio;
  final String? fechaExpiracion;
  final int minutosInactividadMaximos;
  final int? idUsuario;
  final int? idCliente;
  final String username;
  final String nombreCliente;
  final bool biometriaFacialActiva;
  final bool totpActivo;
  final String? mensaje;

  LoginResponseDto copyWith({
    String? username,
    bool? biometriaFacialActiva,
    bool? totpActivo,
  }) =>
      LoginResponseDto(
        tokenSesion: tokenSesion,
        activa: activa,
        tipoToken: tipoToken,
        fechaInicio: fechaInicio,
        fechaExpiracion: fechaExpiracion,
        minutosInactividadMaximos: minutosInactividadMaximos,
        idUsuario: idUsuario,
        idCliente: idCliente,
        username: username ?? this.username,
        nombreCliente: nombreCliente,
        biometriaFacialActiva:
            biometriaFacialActiva ?? this.biometriaFacialActiva,
        totpActivo: totpActivo ?? this.totpActivo,
        mensaje: mensaje,
      );

  factory LoginResponseDto.fromJson(Map<String, dynamic> json) =>
      LoginResponseDto(
        tokenSesion: json['tokenSesion']?.toString() ?? '',
        activa: json['activa'] == true,
        tipoToken: json['tipoToken']?.toString() ?? 'Bearer',
        fechaInicio: json['fechaInicio']?.toString(),
        fechaExpiracion: json['fechaExpiracion']?.toString(),
        minutosInactividadMaximos:
            (json['minutosInactividadMaximos'] as num?)?.toInt() ?? 5,
        idUsuario: (json['idUsuario'] as num?)?.toInt(),
        idCliente: (json['idCliente'] as num?)?.toInt(),
        username: json['username']?.toString() ?? '',
        nombreCliente: json['nombreCliente']?.toString() ?? '',
        biometriaFacialActiva: json['biometriaFacialActiva'] == true,
        totpActivo: json['totpActivo'] == true,
        mensaje: json['mensaje']?.toString(),
      );
}

class TotpConfigResultDto {
  const TotpConfigResultDto({
    required this.totpActivo,
    this.issuer,
    this.cuenta,
    this.secret,
    this.secretFormateado,
    this.otpauthUri,
    this.qrDataUri,
    this.fechaActivacion,
    required this.mensaje,
  });

  final bool totpActivo;
  final String? issuer;
  final String? cuenta;
  final String? secret;
  final String? secretFormateado;
  final String? otpauthUri;
  final String? qrDataUri;
  final String? fechaActivacion;
  final String mensaje;

  factory TotpConfigResultDto.fromJson(Map<String, dynamic> json) =>
      TotpConfigResultDto(
        totpActivo: json['totpActivo'] == true,
        issuer: json['issuer']?.toString(),
        cuenta: json['cuenta']?.toString(),
        secret: json['secret']?.toString(),
        secretFormateado: json['secretFormateado']?.toString(),
        otpauthUri: json['otpauthUri']?.toString(),
        qrDataUri: json['qrDataUri']?.toString(),
        fechaActivacion: json['fechaActivacion']?.toString(),
        mensaje: json['mensaje']?.toString() ??
            'Configuración de Google Authenticator actualizada.',
      );
}

class BiometriaConfigResultDto {
  const BiometriaConfigResultDto({
    required this.biometriaFacialActiva,
    required this.mensaje,
  });

  final bool biometriaFacialActiva;
  final String mensaje;

  factory BiometriaConfigResultDto.fromJson(Map<String, dynamic> json) =>
      BiometriaConfigResultDto(
        biometriaFacialActiva: json['biometriaFacialActiva'] == true,
        mensaje: json['mensaje']?.toString() ??
            'Configuración de reconocimiento facial actualizada.',
      );
}

class ValidarSesionDetalleDto {
  const ValidarSesionDetalleDto({
    required this.valida,
    this.username,
    this.curp,
    this.biometriaFacialActiva,
    this.totpActivo,
    this.mensaje,
  });

  final bool valida;
  final String? username;
  final String? curp;
  final bool? biometriaFacialActiva;
  final bool? totpActivo;
  final String? mensaje;

  factory ValidarSesionDetalleDto.fromJson(Map<String, dynamic> json) =>
      ValidarSesionDetalleDto(
        valida: json['valida'] == true,
        username: json['username']?.toString(),
        curp: json['curp']?.toString(),
        biometriaFacialActiva: json['biometriaFacialActiva'] is bool
            ? json['biometriaFacialActiva'] as bool
            : null,
        totpActivo:
            json['totpActivo'] is bool ? json['totpActivo'] as bool : null,
        mensaje: json['mensaje']?.toString(),
      );
}

class AuthRepository {
  AuthRepository(this._api);

  final ApiClient _api;

  Future<LoginResponseDto> login({
    required String username,
    String? password,
    String? biometricoFacialEmbedding,
  }) async {
    final body = <String, dynamic>{
      'username': username.trim().toLowerCase(),
      if (password != null && password.isNotEmpty) 'password': password,
      if (biometricoFacialEmbedding != null &&
          biometricoFacialEmbedding.trim().isNotEmpty)
        'biometricoFacialEmbedding': biometricoFacialEmbedding.trim(),
    };
    final res = await _api.post('/auth/login', body: body);
    return LoginResponseDto.fromJson(res.data as Map<String, dynamic>);
  }

  Future<bool> validarSesion(String token) async {
    final detalle = await validarSesionDetalle(token);
    return detalle.valida;
  }

  Future<ValidarSesionDetalleDto> validarSesionDetalle(String token) async {
    final res = await _api.get(
      '/auth/validar-sesion',
      headers: {'Authorization': 'Bearer $token'},
    );
    if (res.data is Map<String, dynamic>) {
      return ValidarSesionDetalleDto.fromJson(
        res.data as Map<String, dynamic>,
      );
    }
    return const ValidarSesionDetalleDto(valida: true);
  }

  Future<BiometriaConfigResultDto> configurarBiometriaFacial({
    required String token,
    required String passwordActual,
    String? biometricoFacialEmbedding,
    bool eliminar = false,
  }) async {
    final res = await _api.post(
      '/auth/biometria-facial',
      headers: {'Authorization': 'Bearer $token'},
      body: {
        'passwordActual': passwordActual,
        if (biometricoFacialEmbedding != null &&
            biometricoFacialEmbedding.trim().isNotEmpty)
          'biometricoFacialEmbedding': biometricoFacialEmbedding.trim(),
        'eliminar': eliminar,
      },
    );
    return BiometriaConfigResultDto.fromJson(res.data as Map<String, dynamic>);
  }

  Future<bool> consultarEstadoBiometria(String token) async {
    final res = await _api.get(
      '/auth/biometria-facial/estado',
      headers: {'Authorization': 'Bearer $token'},
    );
    if (res.data is Map<String, dynamic>) {
      return (res.data as Map<String, dynamic>)['biometriaFacialActiva'] ==
          true;
    }
    return false;
  }

  Future<void> logout(String token) async {
    await _api.post(
      '/auth/logout',
      headers: {'Authorization': 'Bearer $token'},
    );
  }

  Future<TotpConfigResultDto> consultarEstadoTotp(String token) async {
    final res = await _api.get(
      '/auth/2fa/totp/estado',
      headers: {'Authorization': 'Bearer $token'},
    );
    return TotpConfigResultDto.fromJson(res.data as Map<String, dynamic>);
  }

  Future<TotpConfigResultDto> generarTotp({
    required String token,
    required String passwordActual,
  }) async {
    final res = await _api.post(
      '/auth/2fa/totp/generar',
      headers: {'Authorization': 'Bearer $token'},
      body: {'passwordActual': passwordActual},
    );
    return TotpConfigResultDto.fromJson(res.data as Map<String, dynamic>);
  }

  Future<TotpConfigResultDto> activarTotp({
    required String token,
    required String codigoTotp,
  }) async {
    final res = await _api.post(
      '/auth/2fa/totp/activar',
      headers: {'Authorization': 'Bearer $token'},
      body: {'codigoTotp': codigoTotp.replaceAll(RegExp(r'\D'), '')},
    );
    return TotpConfigResultDto.fromJson(res.data as Map<String, dynamic>);
  }

  Future<TotpConfigResultDto> desactivarTotp({
    required String token,
    required String passwordActual,
    String? codigoTotp,
  }) async {
    final cleanCode = codigoTotp?.replaceAll(RegExp(r'\D'), '') ?? '';
    final res = await _api.post(
      '/auth/2fa/totp/desactivar',
      headers: {'Authorization': 'Bearer $token'},
      body: {
        'passwordActual': passwordActual,
        if (cleanCode.isNotEmpty) 'codigoTotp': cleanCode,
      },
    );
    return TotpConfigResultDto.fromJson(res.data as Map<String, dynamic>);
  }
}

final authRepositoryProvider = Provider<AuthRepository>(
  (ref) => AuthRepository(ref.watch(apiClientProvider)),
);
