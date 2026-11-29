import 'package:gestopago_app/core/network/strict_decimal_json.dart';
import 'package:gestopago_app/core/widgets/app_feedback.dart';
import 'package:gestopago_app/core/widgets/modern_selectors.dart';

const List<String> kIngresoMensualPresets = [
  '5000.00',
  '10000.00',
  '15000.00',
  '20000.00',
  '25000.00',
  '30000.00',
  '40000.00',
  '50000.00',
  '75000.00',
  '100000.00',
];

class OcupacionCatalogItem {
  const OcupacionCatalogItem(this.nombre, this.sector);

  final String nombre;
  final String sector;
}

const List<OcupacionCatalogItem> kOcupacionesCatalog = [
  OcupacionCatalogItem('Empleado Sector Privado', 'Corporativo'),
  OcupacionCatalogItem('Servidor Público', 'Gobierno'),
  OcupacionCatalogItem('Comerciante', 'Comercio'),
  OcupacionCatalogItem('Empresario o Socio', 'Negocios'),
  OcupacionCatalogItem('Profesionista Independiente', 'Independiente'),
  OcupacionCatalogItem('Ingeniero de Software', 'Tecnología'),
  OcupacionCatalogItem('Analista de Sistemas y Datos', 'Tecnología'),
  OcupacionCatalogItem('Ingeniero Civil o Industrial', 'Ingeniería'),
  OcupacionCatalogItem('Arquitecto', 'Construcción'),
  OcupacionCatalogItem('Diseñador', 'Creativo'),
  OcupacionCatalogItem('Contador Público', 'Finanzas'),
  OcupacionCatalogItem('Administrador de Empresas', 'Negocios'),
  OcupacionCatalogItem('Asesor Financiero o Ejecutivo Bancario', 'Finanzas'),
  OcupacionCatalogItem('Abogado', 'Legal'),
  OcupacionCatalogItem('Médico', 'Salud'),
  OcupacionCatalogItem('Enfermero o Personal de Salud', 'Salud'),
  OcupacionCatalogItem('Docente o Investigador', 'Educación'),
  OcupacionCatalogItem('Ventas y Atención a Clientes', 'Comercial'),
  OcupacionCatalogItem('Mercadotecnia y Comunicación', 'Comercial'),
  OcupacionCatalogItem('Operador de Transporte o Logística', 'Logística'),
  OcupacionCatalogItem('Técnico Especializado u Oficio', 'Servicios'),
  OcupacionCatalogItem('Estudiante Universitario', 'Educación'),
  OcupacionCatalogItem('Hogar', 'Hogar'),
  OcupacionCatalogItem('Pensionado o Jubilado', 'Retiro'),
  OcupacionCatalogItem('Otra Actividad Económica', 'General'),
];

List<SelectOption<String>> buildMoneySelectOptions(
  List<String> presets, {
  String? currentValue,
}) {
  final presetSet = presets.toSet();
  final values = List<String>.from(presets);

  final parsedCurrent =
      currentValue != null ? StrictDecimal.tryParse(currentValue) : null;
  if (parsedCurrent != null) {
    final literal = parsedCurrent.toStrictLiteral();
    if (!presetSet.contains(literal)) {
      values.add(literal);
      values.sort((a, b) => double.parse(a).compareTo(double.parse(b)));
    }
  }

  return values.map((val) {
    final amount = double.tryParse(val) ?? 0.0;
    final isCustom = !presetSet.contains(val);
    return SelectOption<String>(
      value: val,
      label: formatMxn(amount),
      badge: isCustom ? 'Monto actual' : null,
      searchTerms: val,
    );
  }).toList();
}

List<SelectOption<String>> buildOcupacionSelectOptions({
  String? currentValue,
}) {
  final options = kOcupacionesCatalog
      .map(
        (item) => SelectOption<String>(
          value: item.nombre,
          label: item.nombre,
          badge: item.sector,
          searchTerms: item.sector,
        ),
      )
      .toList();

  final trimmed = currentValue?.trim() ?? '';
  if (trimmed.isNotEmpty &&
      !kOcupacionesCatalog.any((item) => item.nombre == trimmed)) {
    options.insert(
      0,
      SelectOption<String>(
        value: trimmed,
        label: trimmed,
        badge: 'Actual',
      ),
    );
  }

  return options;
}
