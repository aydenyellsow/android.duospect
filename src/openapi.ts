import { HttpMethod, OPERATIONS, OperationDef } from './registry/operations';
import { zodToJsonSchema } from './registry/schema';

interface GroupedRestOp {
  op: OperationDef;
  isAlias: boolean;
}

const errorJsonResponse = (description: string) => ({
  description,
  content: {
    'application/json': {
      schema: { $ref: '#/components/schemas/ErrorResponse' },
    },
  },
});

const STANDARD_ERROR_RESPONSES = {
  '400': errorJsonResponse('Bad request (validation or malformed payload)'),
  '401': errorJsonResponse('Unauthorized (missing, invalid, or expired Bearer token)'),
  '403': errorJsonResponse('Forbidden (permission denied by row-level security)'),
  '404': errorJsonResponse('Not found'),
  '409': errorJsonResponse('Conflict (duplicate resource or dependent records exist)'),
  '500': errorJsonResponse('Internal Server Error'),
};

function buildOperationId(baseId: string, method: string, isAlias: boolean): string {
  if (!isAlias) return baseId;
  const suffix = method.charAt(0).toUpperCase() + method.slice(1).toLowerCase();
  return `${baseId}${suffix}`;
}

function buildQueryParameters(ops: OperationDef[]) {
  const paramMap = new Map<
    string,
    { requiredCount: number; schema: Record<string, unknown>; description?: string }
  >();

  for (const op of ops) {
    const jsonSchema = zodToJsonSchema(op.restInput ?? op.input, { openApi: true });
    const props = (jsonSchema.properties as Record<string, Record<string, unknown>>) || {};
    const reqSet = new Set((jsonSchema.required as string[]) || []);

    for (const [name, rawProp] of Object.entries(props)) {
      const { description, ...schemaWithoutDesc } = rawProp;
      const existing = paramMap.get(name);
      if (existing) {
        if (reqSet.has(name)) {
          existing.requiredCount += 1;
        }
      } else {
        paramMap.set(name, {
          requiredCount: reqSet.has(name) ? 1 : 0,
          schema: schemaWithoutDesc,
          description: typeof description === 'string' ? description : undefined,
        });
      }
    }
  }

  return Array.from(paramMap.entries()).map(([name, info]) => ({
    name,
    in: 'query',
    required: info.requiredCount === ops.length,
    schema: info.schema,
    ...(info.description ? { description: info.description } : {}),
  }));
}

function buildPaths(): Record<string, Record<string, unknown>> {
  const grouped = new Map<string, Map<string, GroupedRestOp[]>>();

  const addGrouped = (op: OperationDef, method: HttpMethod, isAlias: boolean) => {
    const pathItem = grouped.get(op.rest.path) ?? new Map<string, GroupedRestOp[]>();
    const methodKey = method.toLowerCase();
    const list = pathItem.get(methodKey) ?? [];
    list.push({ op, isAlias });
    pathItem.set(methodKey, list);
    grouped.set(op.rest.path, pathItem);
  };

  for (const op of OPERATIONS) {
    addGrouped(op, op.rest.method, false);
    for (const alias of op.rest.aliasMethods ?? []) {
      addGrouped(op, alias, true);
    }
  }

  const paths: Record<string, Record<string, unknown>> = {};

  for (const [path, methods] of grouped.entries()) {
    paths[path] = {};
    for (const [method, groupedOps] of methods.entries()) {
      const primaryEntry = groupedOps[0];
      const primary = primaryEntry.op;
      const ops = groupedOps.map((item) => item.op);

      const specOp: Record<string, unknown> = {
        operationId: buildOperationId(primary.operationId, method, primaryEntry.isAlias),
        summary: primary.summary,
      };

      if (primary.rest.source === 'query') {
        const parameters = buildQueryParameters(ops);
        if (parameters.length > 0) {
          specOp.parameters = parameters;
        }
      } else {
        const bodySchema = zodToJsonSchema(primary.restInput ?? primary.input, { openApi: true });
        specOp.requestBody = {
          required: true,
          content: {
            'application/json': {
              schema: bodySchema,
            },
          },
        };
      }

      const responseSchema =
        ops.length === 1
          ? primary.openapi.responseSchema
          : { oneOf: ops.map((o) => o.openapi.responseSchema) };

      const responseDesc =
        ops.length === 1
          ? primary.openapi.responseDescription
          : ops.map((o) => o.openapi.responseDescription).join(' or ');

      specOp.responses = {
        '200': {
          description: responseDesc,
          content: {
            'application/json': {
              schema: responseSchema,
            },
          },
        },
        ...STANDARD_ERROR_RESPONSES,
      };

      paths[path][method] = specOp;
    }
  }

  return paths;
}

export function getOpenApiSpec(baseUrl: string, supabaseUrl: string) {
  const authBase = `${supabaseUrl}/auth/v1`;
  return {
    openapi: '3.1.0',
    info: {
      title: 'duospect API',
      description:
        'API for duospect — life-tracking, habit logging, tasks, personal context (user.md), and shared spaces accountability. Entries use prospect (planned intent) and retrospect (actual record) modes as separate rows to preserve planned vs. actual history.',
      version: '0.1.0',
    },
    servers: [
      {
        url: baseUrl,
        description: 'duospect MCP/REST server',
      },
    ],
    components: {
      securitySchemes: {
        OAuth2: {
          type: 'oauth2',
          description: 'duospect OAuth 2.1 authentication (Supabase Auth)',
          flows: {
            authorizationCode: {
              authorizationUrl: `${authBase}/oauth/authorize`,
              tokenUrl: `${authBase}/oauth/token`,
              refreshUrl: `${authBase}/oauth/token`,
              scopes: {
                openid: 'OpenID profile',
                email: 'Email address access',
                profile: 'Basic user profile',
              },
            },
          },
        },
      },
      schemas: {
        Profile: {
          type: 'object',
          properties: {
            id: { type: 'string', format: 'uuid' },
            display_name: { type: 'string' },
            profile_md: {
              type: 'string',
              description: 'User companion markdown context (user.md)',
            },
            created_at: { type: 'string', format: 'date-time' },
            updated_at: { type: 'string', format: 'date-time' },
          },
        },
        Space: {
          type: 'object',
          properties: {
            id: { type: 'string', format: 'uuid' },
            name: { type: 'string' },
            invite_code: { type: 'string' },
            space_md: {
              type: 'string',
              description: 'Space companion markdown context and guidelines (spaces.md)',
            },
            created_at: { type: 'string', format: 'date-time' },
            updated_at: { type: 'string', format: 'date-time' },
          },
        },
        Action: {
          type: 'object',
          properties: {
            id: { type: 'string', format: 'uuid' },
            space_id: { type: 'string', format: 'uuid' },
            name: { type: 'string' },
            unit: { type: 'string', nullable: true },
            action_md: {
              type: 'string',
              description:
                'Companion markdown context describing the action, instructions, habits, or routines',
            },
            metadata: { type: 'object', additionalProperties: true },
            created_at: { type: 'string', format: 'date-time' },
          },
        },
        Entry: {
          type: 'object',
          properties: {
            id: { type: 'string', format: 'uuid' },
            space_id: { type: 'string', format: 'uuid' },
            action_id: { type: 'string', format: 'uuid' },
            created_by: { type: 'string', format: 'uuid' },
            mode: { type: 'string', enum: ['prospect', 'retrospect'] },
            label: {
              type: 'string',
              nullable: true,
              description: 'Short label identifying the entry',
            },
            value: { type: 'number' },
            start_time: { type: 'string', format: 'date-time' },
            end_time: { type: 'string', format: 'date-time' },
            entry_md: {
              type: 'string',
              nullable: true,
              description: 'Markdown notes, reflections, or journal thoughts',
            },
            metadata: { type: 'object', additionalProperties: true },
            created_at: { type: 'string', format: 'date-time' },
          },
        },
        EntryListItem: {
          allOf: [
            { $ref: '#/components/schemas/Entry' },
            {
              type: 'object',
              properties: {
                action_name: {
                  type: 'string',
                  nullable: true,
                  description: 'Name of the referenced action',
                },
                action_unit: {
                  type: 'string',
                  nullable: true,
                  description: 'Unit of the referenced action',
                },
                created_by_name: {
                  type: 'string',
                  nullable: true,
                  description: 'Display name of the entry creator',
                },
              },
            },
          ],
        },
        Member: {
          type: 'object',
          properties: {
            user_id: { type: 'string', format: 'uuid' },
            display_name: { type: 'string' },
            joined_at: { type: 'string', format: 'date-time' },
          },
        },
        OperationSuccess: {
          type: 'object',
          properties: {
            success: { type: 'boolean' },
            message: { type: 'string' },
            id: { type: 'string', format: 'uuid' },
          },
        },
        ErrorResponse: {
          type: 'object',
          properties: {
            error: { type: 'string' },
            message: { type: 'string' },
          },
          required: ['error'],
        },
      },
    },
    security: [
      {
        OAuth2: ['openid', 'email', 'profile'],
      },
    ],
    paths: buildPaths(),
  };
}
