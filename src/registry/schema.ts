import { z } from 'zod';

export interface JsonSchemaOptions {
  openApi?: boolean;
}

export function dateTimeString(description: string) {
  return z
    .string()
    .min(1)
    .max(64)
    .refine((val) => !Number.isNaN(Date.parse(val)), {
      message: 'Invalid ISO 8601 timestamp',
    })
    .meta({ format: 'date-time' })
    .describe(description);
}

export function zodToJsonSchema(
  schema: z.ZodType,
  opts: JsonSchemaOptions = {}
): Record<string, unknown> {
  const jsonSchema = z.toJSONSchema(schema, {
    io: 'input',
    target: opts.openApi ? 'openapi-3.0' : 'draft-7',
    unrepresentable: 'any',
  }) as Record<string, unknown>;

  delete jsonSchema.$schema;
  return jsonSchema;
}

function unwrapZod4(schema: z.ZodType): z.ZodType {
  let current: any = schema;
  while (current?._zod?.def) {
    const def = current._zod.def;
    if (
      def.type === 'optional' ||
      def.type === 'default' ||
      def.type === 'nullable' ||
      def.type === 'prefault' ||
      def.type === 'readonly'
    ) {
      current = def.innerType;
    } else if (def.type === 'pipe') {
      current = def.in;
    } else {
      break;
    }
  }
  return current;
}

/** Extract query parameters from URLSearchParams and coerce scalar types expected by the schema. */
export function parseQueryParams(
  searchParams: URLSearchParams,
  schema: z.ZodType
): Record<string, unknown> {
  const unwrapped = unwrapZod4(schema) as any;
  const shape: Record<string, z.ZodType> =
    unwrapped?._zod?.def?.type === 'object' ? unwrapped.shape : {};

  const out: Record<string, unknown> = {};
  for (const [key, rawValue] of searchParams.entries()) {
    if (rawValue === '') continue;
    const fieldSchema = shape[key];
    if (!fieldSchema) {
      out[key] = rawValue;
      continue;
    }

    const baseField = unwrapZod4(fieldSchema) as any;
    const fieldType = baseField?._zod?.def?.type;
    if (fieldType === 'number') {
      const num = Number(rawValue);
      out[key] = Number.isNaN(num) ? rawValue : num;
    } else if (fieldType === 'boolean') {
      if (rawValue === 'true') out[key] = true;
      else if (rawValue === 'false') out[key] = false;
      else out[key] = rawValue;
    } else {
      out[key] = rawValue;
    }
  }
  return out;
}

export function formatZodError(err: z.ZodError): string {
  return err.issues
    .map((issue) => {
      const path = issue.path.length > 0 ? `${issue.path.join('.')}: ` : '';
      return `${path}${issue.message}`;
    })
    .join('; ');
}
