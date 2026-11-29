import { SelectOption } from '../components/CustomSelect';
import { StrictDecimal } from '../network/strictDecimal';
import { formatMxn } from '../utils/formatters';

export const INGRESO_MENSUAL_PRESETS: readonly string[] = [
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

export interface OcupacionCatalogItem {
  value: string;
  sector: string;
}

export const OCUPACIONES_CATALOG: readonly OcupacionCatalogItem[] = [
  { value: 'Empleado Sector Privado', sector: 'Corporativo' },
  { value: 'Servidor Público', sector: 'Gobierno' },
  { value: 'Comerciante', sector: 'Comercio' },
  { value: 'Empresario o Socio', sector: 'Negocios' },
  { value: 'Profesionista Independiente', sector: 'Independiente' },
  { value: 'Ingeniero de Software', sector: 'Tecnología' },
  { value: 'Analista de Sistemas y Datos', sector: 'Tecnología' },
  { value: 'Ingeniero Civil o Industrial', sector: 'Ingeniería' },
  { value: 'Arquitecto', sector: 'Construcción' },
  { value: 'Diseñador', sector: 'Creativo' },
  { value: 'Contador Público', sector: 'Finanzas' },
  { value: 'Administrador de Empresas', sector: 'Negocios' },
  { value: 'Asesor Financiero o Ejecutivo Bancario', sector: 'Finanzas' },
  { value: 'Abogado', sector: 'Legal' },
  { value: 'Médico', sector: 'Salud' },
  { value: 'Enfermero o Personal de Salud', sector: 'Salud' },
  { value: 'Docente o Investigador', sector: 'Educación' },
  { value: 'Ventas y Atención a Clientes', sector: 'Comercial' },
  { value: 'Mercadotecnia y Comunicación', sector: 'Comercial' },
  { value: 'Operador de Transporte o Logística', sector: 'Logística' },
  { value: 'Técnico Especializado u Oficio', sector: 'Servicios' },
  { value: 'Estudiante Universitario', sector: 'Educación' },
  { value: 'Hogar', sector: 'Hogar' },
  { value: 'Pensionado o Jubilado', sector: 'Retiro' },
  { value: 'Otra Actividad Económica', sector: 'General' },
];

export function buildMoneyCatalogOptions(
  presets: readonly string[],
  currentValue?: string
): SelectOption[] {
  const normalizedSet = new Set<string>(presets);
  const items: string[] = [...presets];

  const parsedCurrent = currentValue ? StrictDecimal.tryParse(currentValue) : null;
  if (parsedCurrent) {
    const literal = parsedCurrent.toStrictLiteral();
    if (!normalizedSet.has(literal)) {
      items.push(literal);
      items.sort((a, b) => Number(a) - Number(b));
    }
  }

  return items.map((val) => {
    const num = Number(val);
    const isCustom = !normalizedSet.has(val);
    return {
      value: val,
      label: formatMxn(num),
      badge: isCustom ? 'Monto actual' : undefined,
    };
  });
}

export function buildOcupacionCatalogOptions(currentValue?: string): SelectOption[] {
  const options: SelectOption[] = OCUPACIONES_CATALOG.map((item) => ({
    value: item.value,
    label: item.value,
    badge: item.sector,
  }));

  const trimmed = (currentValue ?? '').trim();
  if (trimmed && !OCUPACIONES_CATALOG.some((o) => o.value === trimmed)) {
    options.unshift({
      value: trimmed,
      label: trimmed,
      badge: 'Actual',
    });
  }

  return options;
}
