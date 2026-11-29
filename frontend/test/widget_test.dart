import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:gestopago_app/core/config/app_config.dart';
import 'package:gestopago_app/core/network/dio_client.dart';
import 'package:gestopago_app/core/session/session_storage.dart';
import 'package:gestopago_app/features/catalogo_productos/data/producto_repository.dart';
import 'package:gestopago_app/features/pagos/presentation/pago_screen.dart';
import 'package:gestopago_app/main.dart';

class _TestHttpAdapter implements HttpClientAdapter {
  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    Object? payload;
    int status = 200;

    if (options.path == '/auth/login') {
      final raw = options.data is Map<String, dynamic>
          ? options.data as Map<String, dynamic>
          : jsonDecode(options.data.toString()) as Map<String, dynamic>;
      if (raw['username'] == 'admin@gestopagos.mx') {
        status = 401;
        payload = {
          'codigo': 401,
          'codigoCatalogo': 'AUTENTICACION_2FA_FALLIDA',
          'mensaje': 'Credenciales inválidas',
        };
      } else {
        payload = {
          'tokenSesion': 'test-token-123',
          'activa': true,
          'tipoToken': 'Bearer',
          'minutosInactividadMaximos': 5,
          'idUsuario': 1,
          'idCliente': 10,
          'username': 'ana@correo.com',
          'nombreCliente': 'Ana Lopez',
          'totpActivo': true,
        };
      }
    } else if (options.path == '/auth/backoffice/login') {
      payload = {
        'requiere2fa': true,
        'challengeId': 'ch-001',
        'emailEnmascarado': 'ad***@gestopagos.mx',
        'expiraEnSegundos': 300,
        'mensaje': 'Código enviado a ad***@gestopagos.mx',
      };
    } else if (options.path == '/auth/backoffice/verificar-2fa') {
      payload = {
        'autenticado': true,
        'tokenBackoffice': 'bo-tok-001',
        'email': 'admin@gestopagos.mx',
        'metodoUsado': 'EMAIL_OTP',
      };
    } else if (options.path == '/clientes/consultar') {
      payload = {
        'nombre': 'Ana',
        'apellidoPaterno': 'Lopez',
        'apellidoMaterno': 'Perez',
        'nombreCompleto': 'Ana Lopez Perez',
        'fechaNacimiento': '1995-04-12',
        'edad': 31,
        'curp': 'LOPA950412MDFRRL09',
        'rfc': 'LOPA950412AB1',
        'sexo': 'FEMENINO',
        'idNacionalidad': 1,
        'nacionalidad': 'Mexicana',
        'estadoCivil': 'Soltero',
        'correoElectronico': 'ana@correo.com',
        'telefonoMovil': '5511223344',
        'ocupacion': 'Ingeniera',
        'empresa': 'Tech MX',
        'ingresoMensual': 30000.0,
        'activo': true,
        'totpActivo': true,
        'domicilios': const [],
        'cuentas': [
          {
            'idCuenta': 1,
            'nombreTitular': 'Ana Lopez Perez',
            'numeroCuenta': '4555000011112222',
            'tipoCuenta': 'DEBITO',
            'estatus': 'ACTIVA',
            'saldo': {
              'numeroCuenta': '4555000011112222',
              'saldoDisponible': 2500.0,
              'saldoContable': 2500.0,
            },
          },
        ],
      };
    } else if (options.path == '/cuentas/4555000011112222/saldo') {
      payload = {
        'numeroCuenta': '4555000011112222',
        'saldoDisponible': 2500.0,
        'saldoContable': 2500.0,
      };
    } else if (options.path == '/pagos/historial') {
      payload = <dynamic>[];
    } else if (options.path == '/catalogos/nacionalidades') {
      payload = [
        {
          'idNacionalidad': 1,
          'claveIso': 'MEX',
          'pais': 'México',
          'gentilicio': 'Mexicana',
        },
      ];
    } else if (options.path == '/catalogos/codigos-postales/03100') {
      payload = {
        'codigoPostal': '03100',
        'estado': 'Ciudad de México',
        'municipio': 'Benito Juárez',
        'pais': 'México',
        'colonias': ['Del Valle Centro', 'Insurgentes San Borja'],
      };
    } else if (options.path == '/pagos/validar-referencia') {
      payload = {
        'valida': true,
        'mensaje': 'Referencia verificada con éxito',
        'idServicio': 76,
        'servicio': 'CFE',
        'idProducto': 205,
        'producto': 'Recibo CFE',
        'tipoFront': 2,
        'referenciaNormalizada': '25720381',
        'montoValidado': 150.0,
        'saldoDisponibleActual': 2500.0,
        'saldoSuficiente': true,
      };
    } else if (options.path == '/pagos') {
      status = 502;
      payload = {
        'codigo': -1,
        'codigoGestoPago': '-1',
        'mensaje': 'No autorizado por la API de GestoPago',
        'comprobante': {
          'exitoso': false,
          'codigo': '-1',
          'mensaje': 'Ticket de Pago Fallido (Código -1)',
          'detalleProveedor': 'Código -1 (GestoPago): Operación rechazada por la pasarela del proveedor.',
          'numAutorizacion': 'NO AUTORIZADO',
          'upc': 'FAIL123456',
          'numCuenta': '4555000011112222',
          'idServicio': 76,
          'servicio': 'CFE',
          'idProducto': 205,
          'producto': 'Recibo CFE',
          'referencia': '25720381',
          'montoPagado': 150.0,
          'saldoDisponibleActual': 2500.0,
          'emailEnviado': true,
        },
      };
    } else if (options.path == '/clientes/buscar') {
      payload = <dynamic>[];
    } else if (options.path == '/cuentas/activas') {
      payload = <dynamic>[];
    } else {
      payload = <String, dynamic>{};
    }

    return ResponseBody.fromString(
      jsonEncode(payload),
      status,
      headers: {
        Headers.contentTypeHeader: [Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

Dio _buildMockDio() {
  final dio = Dio(BaseOptions(baseUrl: AppEnvironment.productionBaseUrl));
  dio.httpClientAdapter = _TestHttpAdapter();
  return dio;
}

void main() {
  test('URL base predeterminada apunta a produccion sin servidor local', () {
    expect(
      AppEnvironment.defaultBaseUrl,
      'https://gesto-pagos-api.onrender.com',
    );
  });

  testWidgets(
      'LoginScreen oculta configuracion de servidor y backoffice directo, y navega a Onboarding',
      (WidgetTester tester) async {
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          dioProvider.overrideWithValue(_buildMockDio()),
          tokenStorageProvider.overrideWithValue(InMemoryTokenStorage()),
        ],
        child: const GestoPagosApp(),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Iniciar Sesión'), findsOneWidget);
    expect(find.byIcon(Icons.dns_outlined), findsNothing);
    expect(find.text('Abrir Portal BackOffice / Admin'), findsNothing);

    final onboardingBtn = find.text('Crear nueva cuenta');
    await tester.ensureVisible(onboardingBtn);
    await tester.tap(onboardingBtn);
    await tester.pumpAndSettle();
    expect(find.text('Abrir Cuenta Digital'), findsOneWidget);
  });

  testWidgets('Inicia sesion en Portal Cliente y muestra saldo y temporizador', (
    WidgetTester tester,
  ) async {
    final container = ProviderContainer(
      overrides: [
        dioProvider.overrideWithValue(_buildMockDio()),
        tokenStorageProvider.overrideWithValue(InMemoryTokenStorage()),
      ],
    );
    addTearDown(container.dispose);

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const GestoPagosApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.enterText(
      find.widgetWithText(TextFormField, 'Correo electrónico'),
      'ana@correo.com',
    );
    await tester.enterText(
      find.widgetWithText(TextFormField, 'Contraseña'),
      'Password#1',
    );
    await tester.tap(find.text('Iniciar sesión'));
    await tester.pumpAndSettle();

    expect(find.textContaining('05:00'), findsOneWidget);
    expect(find.text('\$2,500.00 MXN'), findsAtLeastNWidgets(1));
    expect(find.text('Saldo contable total'), findsOneWidget);
    await tester.scrollUntilVisible(find.text('Actividad Reciente'), 200);
    expect(find.text('Actividad Reciente'), findsOneWidget);

    await tester.tap(find.byIcon(Icons.logout));
    await tester.pumpAndSettle();
    expect(find.text('Iniciar Sesión'), findsOneWidget);
  });

  testWidgets('Login administrativo abre 2FA con 6 casillas OTP y accede a Consola Operativa',
      (WidgetTester tester) async {
    final container = ProviderContainer(
      overrides: [
        dioProvider.overrideWithValue(_buildMockDio()),
        tokenStorageProvider.overrideWithValue(InMemoryTokenStorage()),
      ],
    );
    addTearDown(container.dispose);

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const GestoPagosApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.enterText(
      find.widgetWithText(TextFormField, 'Correo electrónico'),
      'admin@gestopagos.mx',
    );
    await tester.enterText(
      find.widgetWithText(TextFormField, 'Contraseña'),
      'AdminPass#1',
    );
    await tester.tap(find.text('Iniciar sesión'));
    await tester.pumpAndSettle();

    expect(find.text('Verificación en Dos Pasos'), findsOneWidget);
    // Ingresar 6 dígitos en la primera casilla (soporta pegado/entrada completa)
    await tester.enterText(find.byKey(const ValueKey('otp_box_0')), '123456');
    await tester.pumpAndSettle();

    await tester.tap(find.text('Verificar e ingresar'));
    await tester.pumpAndSettle();

    expect(find.text('Consola Operativa'), findsOneWidget);
    expect(find.byIcon(Icons.dns_outlined), findsNothing);

    await tester.tap(find.text('Salir'));
    await tester.pumpAndSettle();
    expect(find.text('Iniciar Sesión'), findsOneWidget);
  });

  testWidgets(
      'Onboarding valida en vivo minimo 3 caracteres, resuelve CP 03100 y ofrece catalogo de montos',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 1400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          dioProvider.overrideWithValue(_buildMockDio()),
          tokenStorageProvider.overrideWithValue(InMemoryTokenStorage()),
        ],
        child: const GestoPagosApp(),
      ),
    );
    await tester.pumpAndSettle();

    final onboardingBtn = find.text('Crear nueva cuenta');
    await tester.ensureVisible(onboardingBtn);
    await tester.tap(onboardingBtn);
    await tester.pumpAndSettle();

    // Validación en vivo (< 3 caracteres) sin presionar Siguiente
    final nombreField = find.widgetWithText(
      TextFormField,
      'Primer nombre (mín. 3 caracteres) *',
    );
    await tester.enterText(nombreField, 'Al');
    await tester.pump();
    expect(
      find.text('El nombre debe tener entre 3 y 50 caracteres.'),
      findsOneWidget,
    );

    // Completar Paso 0 válido
    await tester.enterText(nombreField, 'Alejandro');
    await tester.enterText(
      find.widgetWithText(
        TextFormField,
        'Apellido paterno (mín. 3 caracteres) *',
      ),
      'Ramirez',
    );
    await tester.enterText(
      find.widgetWithText(
        TextFormField,
        'Apellido materno (mín. 3 caracteres) *',
      ),
      'Gomez',
    );
    await tester.enterText(
      find.widgetWithText(TextFormField, 'CURP (18 caracteres) *'),
      'RAGA950520HDFRRL09',
    );
    await tester.enterText(
      find.widgetWithText(TextFormField, 'RFC con homoclave *'),
      'RAGA950520AB1',
    );
    await tester.pumpAndSettle();

    await tester.tap(find.text('Siguiente'));
    await tester.pumpAndSettle();

    // Paso 1: ingresar CP 03100 y verificar autocompletado de Estado y Municipio + colonias del CP
    await tester.enterText(
      find.widgetWithText(TextFormField, 'Código Postal (5 dígitos) *'),
      '03100',
    );
    await tester.pumpAndSettle();
    expect(find.text('Ciudad de México'), findsOneWidget);
    expect(find.text('Benito Juárez'), findsOneWidget);

    // Validación en vivo de Calle (< 3 caracteres)
    final calleField = find.widgetWithText(
      TextFormField,
      'Calle (mín. 3 caracteres, sin "#") *',
    );
    await tester.ensureVisible(calleField);
    await tester.enterText(calleField, 'Av');
    await tester.pump();
    expect(
      find.text('La calle debe tener entre 3 y 150 caracteres.'),
      findsOneWidget,
    );
  });

  testWidgets(
      'PagoScreen muestra Ticket de Pago Fallido con UPC y codigo -1 de GestoPago cuando no es autorizado',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 1400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final container = ProviderContainer(
      overrides: [
        dioProvider.overrideWithValue(_buildMockDio()),
        tokenStorageProvider.overrideWithValue(InMemoryTokenStorage()),
      ],
    );
    addTearDown(container.dispose);

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const GestoPagosApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.enterText(
      find.widgetWithText(TextFormField, 'Correo electrónico'),
      'ana@correo.com',
    );
    await tester.enterText(
      find.widgetWithText(TextFormField, 'Contraseña'),
      'Password#1',
    );
    await tester.tap(find.text('Iniciar sesión'));
    await tester.pumpAndSettle();

    // Abrir PagoScreen sobre la sesión autenticada
    final navContext = tester.element(find.byType(Scaffold).first);
    Navigator.of(navContext).push(
      MaterialPageRoute<void>(
        builder: (_) => const PagoScreen(
          producto: ProductItemDto(
            idProducto: 205,
            idServicio: 76,
            servicio: 'CFE',
            producto: 'Recibo CFE',
            tipoFront: 2,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    await tester.enterText(
      find.widgetWithText(TextFormField, 'Referencia o línea de captura *'),
      '25720381',
    );
    await tester.enterText(
      find.widgetWithText(
        TextFormField,
        'Importe a pagar (1.00 - 10,000.00) *',
      ),
      '150.00',
    );
    final validarBtn = find.text('Validar y continuar');
    await tester.ensureVisible(validarBtn);
    await tester.tap(validarBtn);
    await tester.pumpAndSettle();

    // Fase 2: ingresar código Google Authenticator, confirmar explícitamente y pagar -> backend devuelve 502 con código -1 y UPC
    await tester.enterText(
      find.widgetWithText(
        TextField,
        'Código de 6 dígitos (Google Authenticator)',
      ),
      '482910',
    );
    await tester.pumpAndSettle();

    final checkbox = find.byType(CheckboxListTile);
    await tester.ensureVisible(checkbox);
    await tester.tap(checkbox);
    await tester.pumpAndSettle();

    final pagarBtn = find.text('Confirmar y pagar');
    await tester.ensureVisible(pagarBtn);
    await tester.tap(pagarBtn);
    await tester.pumpAndSettle();

    expect(find.text('Ticket de Pago Fallido'), findsOneWidget);
    expect(find.text('NO AUTORIZADO'), findsOneWidget);
    expect(find.text('Aclaraciones y Soporte:'), findsOneWidget);
    expect(find.text('FAIL123456'), findsOneWidget);
    expect(
      find.textContaining('Sin cargo aplicado'),
      findsOneWidget,
    );

    final cerrarBtn = find.text('Cerrar');
    await tester.ensureVisible(cerrarBtn);
    await tester.tap(cerrarBtn);
    await tester.pumpAndSettle();

    await tester.tap(find.byIcon(Icons.logout));
    await tester.pumpAndSettle();
  });
}
