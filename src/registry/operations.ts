import { SupabaseClient } from '@supabase/supabase-js';
import { z } from 'zod';
import { Database } from '../types/database';
import { createAction, deleteAction, listActions, updateAction } from '../tools/actions';
import { createEntry, deleteEntry, listEntries, updateEntry } from '../tools/entries';
import { listMembers } from '../tools/members';
import { getProfile, updateProfile } from '../tools/profiles';
import {
  createSpace,
  getSpace,
  joinSpace,
  leaveSpace,
  listSpaces,
  updateSpace,
} from '../tools/spaces';
import { dateTimeString } from './schema';

export type HttpMethod = 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE';

export interface OperationContext {
  supabase: SupabaseClient<Database>;
  userId: string;
}

export interface RestBinding {
  method: HttpMethod;
  aliasMethods?: HttpMethod[];
  path: string;
  source: 'query' | 'body';
  /** Disambiguates operations sharing the same path + method (e.g. GET /api/spaces). */
  match?: (url: URL) => boolean;
  /** Optional REST-specific preprocessing before schema validation. */
  preprocess?: (raw: Record<string, unknown>, url: URL) => Record<string, unknown>;
}

export interface OperationOpenApiMeta {
  responseDescription: string;
  responseSchema: Record<string, unknown>;
}

export interface OperationDef<
  TMcpInput extends z.ZodType = z.ZodType,
  TRestInput extends z.ZodType = TMcpInput,
> {
  name: string;
  operationId: string;
  summary: string;
  description: string;
  input: TMcpInput;
  restInput?: TRestInput;
  rest: RestBinding;
  openapi: OperationOpenApiMeta;
  execute: (
    input: z.infer<TMcpInput> | z.infer<TRestInput>,
    ctx: OperationContext
  ) => Promise<unknown>;
}

function defineOperation<
  TMcpInput extends z.ZodType,
  TRestInput extends z.ZodType = TMcpInput,
>(def: OperationDef<TMcpInput, TRestInput>): OperationDef<any, any> {
  return def;
}

const uuidField = (description: string) => z.string().uuid().describe(description);
const nameField = (description: string) => z.string().trim().min(1).max(120).describe(description);
const markdownField = (description: string) =>
  z.string().max(100_000, 'Markdown content exceeds 100,000 characters').describe(description);
const metadataField = (description: string) =>
  z
    .record(z.string(), z.unknown())
    .refine(
      (obj) => Object.keys(obj).length <= 100 && JSON.stringify(obj).length <= 16_384,
      { message: 'metadata must have at most 100 keys and <= 16KB serialized' }
    )
    .describe(description)
    .optional();

const deleteResultSchema = (description: string): OperationOpenApiMeta => ({
  responseDescription: description,
  responseSchema: { $ref: '#/components/schemas/OperationSuccess' },
});

const labelField = (description: string) =>
  z.string().trim().max(200).describe(description).nullable().optional();

const hasValidTimeOrder = (data: { start_time?: string; end_time?: string }) =>
  !(data.start_time && data.end_time) ||
  Date.parse(data.end_time) >= Date.parse(data.start_time);

const requireAnyField = <T extends z.ZodRawShape>(
  schema: z.ZodObject<T>,
  fields: readonly (keyof T & string)[]
) =>
  schema.refine(
    (data) => {
      const record = data as Record<string, unknown>;
      return fields.some((field) => record[field] !== undefined);
    },
    {
      message: `At least one field to update is required (${fields.join(', ')})`,
    }
  );

const createEntryBase = z.object({
  space_id: uuidField('UUID of the space'),
  action_id: uuidField('UUID of the action categorizing this entry'),
  mode: z
    .enum(['prospect', 'retrospect'])
    .describe('Entry mode: prospect (planned/future) or retrospect (past/logged)'),
  label: labelField(
    'Optional short label identifying the entry (e.g. "Morning run", "Read chapter 5")'
  ),
  value: z
    .number()
    .finite()
    .describe('Numeric value (e.g. 0/1 for tasks, distance for run, score 1-10 for journal)'),
  start_time: dateTimeString('ISO 8601 start timestamp'),
  end_time: dateTimeString('ISO 8601 end timestamp (must be on or after start_time)'),
  entry_md: markdownField(
    'Optional markdown notes, thoughts, or reflections for the entry'
  )
    .nullable()
    .optional(),
  metadata: metadataField('Optional JSON metadata object'),
});

const createEntryMcpSchema = createEntryBase.refine(hasValidTimeOrder, {
  message: 'end_time must be on or after start_time',
});

const createEntryRestSchema = createEntryBase
  .extend({
    value: createEntryBase.shape.value.default(0),
    start_time: dateTimeString('ISO 8601 start timestamp (defaults to current time)').optional(),
    end_time: dateTimeString(
      'ISO 8601 end timestamp (defaults to start_time for instant logs)'
    ).optional(),
  })
  .transform((data) => {
    const nowIso = new Date().toISOString();
    const startTime = data.start_time || nowIso;
    const endTime = data.end_time || startTime;
    return {
      ...data,
      start_time: startTime,
      end_time: endTime,
    };
  })
  .refine(hasValidTimeOrder, {
    message: 'end_time must be on or after start_time',
  });

export const OPERATIONS: readonly OperationDef[] = [
  defineOperation({
    name: 'get_profile',
    operationId: 'getProfile',
    summary: 'Get the current user profile and user.md companion context',
    description: 'Get the current user profile and user.md companion markdown context.',
    input: z.object({}),
    rest: { method: 'GET', path: '/api/profile', source: 'query' },
    openapi: {
      responseDescription: 'User profile',
      responseSchema: { $ref: '#/components/schemas/Profile' },
    },
    execute: async (_input, ctx) => getProfile(ctx.supabase, ctx.userId),
  }),

  defineOperation({
    name: 'update_profile',
    operationId: 'updateProfile',
    summary: 'Update display name or user.md companion context',
    description: 'Update the user display name or user.md companion markdown context.',
    input: requireAnyField(
      z.object({
        display_name: nameField('Updated display name').optional(),
        profile_md: markdownField('Updated user.md companion markdown context').optional(),
      }),
      ['display_name', 'profile_md']
    ),
    rest: {
      method: 'PATCH',
      aliasMethods: ['POST'],
      path: '/api/profile',
      source: 'body',
    },
    openapi: {
      responseDescription: 'Updated profile',
      responseSchema: { $ref: '#/components/schemas/Profile' },
    },
    execute: async (input, ctx) =>
      updateProfile(ctx.supabase, ctx.userId, {
        display_name: input.display_name,
        profile_md: input.profile_md,
      }),
  }),

  defineOperation({
    name: 'list_spaces',
    operationId: 'listSpaces',
    summary: 'List all spaces for the authenticated user, or get a single space by space_id',
    description: 'List all spaces the authenticated user belongs to.',
    input: z.object({}),
    rest: {
      method: 'GET',
      path: '/api/spaces',
      source: 'query',
      match: (url) => !url.searchParams.has('space_id'),
    },
    openapi: {
      responseDescription: 'List of spaces',
      responseSchema: {
        type: 'array',
        items: { $ref: '#/components/schemas/Space' },
      },
    },
    execute: async (_input, ctx) => listSpaces(ctx.supabase),
  }),

  defineOperation({
    name: 'get_space',
    operationId: 'getSpace',
    summary: 'Get details of a space including its space.md markdown context and invite code',
    description:
      'Get details of a space including its space.md markdown context and invite code.',
    input: z.object({
      space_id: uuidField('UUID of the space'),
    }),
    rest: {
      method: 'GET',
      path: '/api/spaces',
      source: 'query',
      match: (url) => url.searchParams.has('space_id'),
    },
    openapi: {
      responseDescription: 'Single space',
      responseSchema: { $ref: '#/components/schemas/Space' },
    },
    execute: async (input, ctx) => getSpace(ctx.supabase, input.space_id),
  }),

  defineOperation({
    name: 'update_space',
    operationId: 'updateSpace',
    summary: 'Update a space name or space.md markdown context',
    description: 'Update a space name or its space.md markdown context/guidelines.',
    input: requireAnyField(
      z.object({
        space_id: uuidField('UUID of the space'),
        name: nameField('Updated space name').optional(),
        space_md: markdownField('Updated space.md markdown context').optional(),
      }),
      ['name', 'space_md']
    ),
    rest: { method: 'PATCH', path: '/api/spaces', source: 'body' },
    openapi: {
      responseDescription: 'Updated space',
      responseSchema: { $ref: '#/components/schemas/Space' },
    },
    execute: async (input, ctx) =>
      updateSpace(ctx.supabase, input.space_id, {
        name: input.name,
        space_md: input.space_md,
      }),
  }),

  defineOperation({
    name: 'create_space',
    operationId: 'createSpace',
    summary: 'Create a new space',
    description:
      'Create a new space. Returns the created space including its permanent invite code.',
    input: z.object({
      name: nameField('Name of the space'),
    }),
    rest: { method: 'POST', path: '/api/spaces', source: 'body' },
    openapi: {
      responseDescription: 'Created space',
      responseSchema: { $ref: '#/components/schemas/Space' },
    },
    execute: async (input, ctx) => createSpace(ctx.supabase, input.name),
  }),

  defineOperation({
    name: 'join_space',
    operationId: 'joinSpace',
    summary: 'Join an existing shared space using invite code',
    description: 'Join an existing shared space using its invite code.',
    input: z.object({
      invite_code: z
        .string()
        .trim()
        .length(8)
        .describe('The 8-character invite code of the space'),
    }),
    rest: { method: 'POST', path: '/api/spaces/join', source: 'body' },
    openapi: {
      responseDescription: 'Space joined',
      responseSchema: { $ref: '#/components/schemas/Space' },
    },
    execute: async (input, ctx) => joinSpace(ctx.supabase, input.invite_code),
  }),

  defineOperation({
    name: 'leave_space',
    operationId: 'leaveSpace',
    summary: 'Leave a space voluntarily',
    description: 'Leave a space voluntarily. Your entries remain in the space.',
    input: z.object({
      space_id: uuidField('UUID of the space to leave'),
    }),
    rest: { method: 'POST', path: '/api/spaces/leave', source: 'body' },
    openapi: deleteResultSchema('Left space confirmation'),
    execute: async (input, ctx) => leaveSpace(ctx.supabase, input.space_id),
  }),

  defineOperation({
    name: 'list_members',
    operationId: 'listMembers',
    summary: 'List all members of a space',
    description: 'List all members of a space with their display names and join dates.',
    input: z.object({
      space_id: uuidField('UUID of the space'),
    }),
    rest: { method: 'GET', path: '/api/members', source: 'query' },
    openapi: {
      responseDescription: 'List of space members',
      responseSchema: {
        type: 'array',
        items: { $ref: '#/components/schemas/Member' },
      },
    },
    execute: async (input, ctx) => listMembers(ctx.supabase, input.space_id),
  }),

  defineOperation({
    name: 'list_actions',
    operationId: 'listActions',
    summary: 'List actions (habits, trackers, tasks) in a space',
    description: 'List all actions (activities, habits, tasks) defined in a space.',
    input: z.object({
      space_id: uuidField('UUID of the space'),
    }),
    rest: { method: 'GET', path: '/api/actions', source: 'query' },
    openapi: {
      responseDescription: 'List of actions',
      responseSchema: {
        type: 'array',
        items: { $ref: '#/components/schemas/Action' },
      },
    },
    execute: async (input, ctx) => listActions(ctx.supabase, input.space_id),
  }),

  defineOperation({
    name: 'create_action',
    operationId: 'createAction',
    summary: 'Create an action (habit/tracker/task) in a space',
    description: 'Create a new action in a space to categorize entries.',
    input: z.object({
      space_id: uuidField('UUID of the space'),
      name: nameField('Name of the action (e.g. Tasks, Running, Reading, Journal)'),
      unit: z
        .string()
        .trim()
        .max(32)
        .nullable()
        .describe(
          'Optional unit of measurement (e.g. km, pages, mood, minutes, or null for completion)'
        )
        .optional(),
      action_md: markdownField(
        'Optional companion markdown context describing the action, instructions, habits, or routines'
      ).optional(),
      metadata: metadataField('Optional JSON metadata object'),
    }),
    rest: { method: 'POST', path: '/api/actions', source: 'body' },
    openapi: {
      responseDescription: 'Created action',
      responseSchema: { $ref: '#/components/schemas/Action' },
    },
    execute: async (input, ctx) =>
      createAction(ctx.supabase, {
        space_id: input.space_id,
        name: input.name,
        unit: input.unit,
        action_md: input.action_md,
        metadata: input.metadata,
      }),
  }),

  defineOperation({
    name: 'update_action',
    operationId: 'updateAction',
    summary: 'Update an action in a space',
    description:
      'Update an existing action (name, unit, action_md companion markdown description, metadata).',
    input: requireAnyField(
      z.object({
        action_id: uuidField('UUID of the action to update'),
        name: nameField('Updated name of the action').optional(),
        unit: z
          .string()
          .trim()
          .max(32)
          .nullable()
          .describe('Updated unit of measurement (cannot be changed if entries exist)')
          .optional(),
        action_md: markdownField(
          'Updated companion markdown context describing the action'
        ).optional(),
        metadata: metadataField('Updated JSON metadata object'),
      }),
      ['name', 'unit', 'action_md', 'metadata']
    ),
    rest: {
      method: 'PATCH',
      aliasMethods: ['PUT'],
      path: '/api/actions',
      source: 'body',
    },
    openapi: {
      responseDescription: 'Updated action',
      responseSchema: { $ref: '#/components/schemas/Action' },
    },
    execute: async (input, ctx) =>
      updateAction(ctx.supabase, {
        action_id: input.action_id,
        name: input.name,
        unit: input.unit,
        action_md: input.action_md,
        metadata: input.metadata,
      }),
  }),

  defineOperation({
    name: 'delete_action',
    operationId: 'deleteAction',
    summary: 'Delete an action from a space if no entries exist under it',
    description:
      'Delete an action from a space. Fails if any entries are linked to this action.',
    input: z.object({
      action_id: uuidField('UUID of the action to delete'),
    }),
    rest: { method: 'DELETE', path: '/api/actions', source: 'body' },
    openapi: deleteResultSchema('Deleted action confirmation'),
    execute: async (input, ctx) => deleteAction(ctx.supabase, input.action_id),
  }),

  defineOperation({
    name: 'list_entries',
    operationId: 'listEntries',
    summary: 'List entries (logs or plans) in a space',
    description:
      'Query tracked entries in a space with optional filters (time range, action, author, mode), including joined action_name, action_unit, and created_by_name. Defaults to the last 7 days when start and end are omitted; custom start/end ranges are bounded to at most 90 days.',
    input: z
      .object({
        space_id: uuidField('UUID of the space'),
        start: dateTimeString(
          'ISO 8601 start timestamp filter (inclusive). Defaults to 7 days ago when start and end are omitted.'
        ).optional(),
        end: dateTimeString('ISO 8601 end timestamp filter (inclusive)').optional(),
        action_id: uuidField('Optional action UUID filter').optional(),
        created_by: uuidField('Optional creator user UUID filter').optional(),
        mode: z
          .enum(['prospect', 'retrospect'])
          .describe('Filter by mode: prospect (planned) or retrospect (logged)')
          .optional(),
        sort_by: z
          .enum(['start_time', 'end_time', 'value', 'created_at'])
          .describe('Field to sort entries by (default: start_time)')
          .optional(),
        order: z
          .enum(['asc', 'desc'])
          .describe('Sort direction: asc or desc (default: desc)')
          .optional(),
        limit: z
          .number()
          .int()
          .min(1)
          .max(100)
          .describe('Maximum number of entries to return (1-100, default: 50)')
          .optional(),
        offset: z
          .number()
          .int()
          .min(0)
          .describe('Number of entries to skip for pagination (default: 0)')
          .optional(),
        include_notes: z
          .boolean()
          .describe('Include entry_md and metadata in each entry (default: true)')
          .optional(),
      })
      .refine(
        (data) => {
          if (!data.start || !data.end) return true;
          const startMs = Date.parse(data.start);
          const endMs = Date.parse(data.end);
          return endMs >= startMs && endMs - startMs <= 90 * 24 * 60 * 60 * 1000;
        },
        {
          message: 'end must be on or after start and the date range cannot exceed 90 days',
          path: ['end'],
        }
      ),
    rest: {
      method: 'GET',
      path: '/api/entries',
      source: 'query',
    },
    openapi: {
      responseDescription: 'List of entries',
      responseSchema: {
        type: 'array',
        items: { $ref: '#/components/schemas/EntryListItem' },
      },
    },
    execute: async (input, ctx) =>
      listEntries(ctx.supabase, {
        space_id: input.space_id,
        start: input.start,
        end: input.end,
        action_id: input.action_id,
        created_by: input.created_by,
        mode: input.mode,
        sort_by: input.sort_by,
        order: input.order,
        limit: input.limit,
        offset: input.offset,
        include_notes: input.include_notes,
      }),
  }),

  defineOperation({
    name: 'create_entry',
    operationId: 'createEntry',
    summary: 'Create an entry (prospect or retrospect)',
    description:
      'Create a new entry under an action in a space. Can be a planned intent (prospect) or logged activity (retrospect).',
    input: createEntryMcpSchema,
    restInput: createEntryRestSchema,
    rest: {
      method: 'POST',
      path: '/api/entries',
      source: 'body',
      preprocess: (raw) => ({
        ...raw,
        start_time: raw.start_time === '' ? undefined : raw.start_time,
        end_time: raw.end_time === '' ? undefined : raw.end_time,
      }),
    },
    openapi: {
      responseDescription: 'Created entry',
      responseSchema: { $ref: '#/components/schemas/Entry' },
    },
    execute: async (input, ctx) =>
      createEntry(ctx.supabase, {
        space_id: input.space_id,
        action_id: input.action_id,
        created_by: ctx.userId,
        mode: input.mode,
        label: input.label,
        value: input.value,
        start_time: input.start_time,
        end_time: input.end_time,
        entry_md: input.entry_md,
        metadata: input.metadata,
      }),
  }),

  defineOperation({
    name: 'update_entry',
    operationId: 'updateEntry',
    summary: 'Update an entry (label, value, notes, or timestamps)',
    description:
      'Update an existing entry (label, value, entry_md, timestamps, or metadata). Mode, action, space, and creator are immutable.',
    input: requireAnyField(
      z.object({
        entry_id: uuidField('UUID of the entry to update'),
        label: labelField('Updated short label for the entry'),
        value: z.number().finite().describe('New numeric value').optional(),
        entry_md: markdownField('Updated markdown notes or reflections').nullable().optional(),
        start_time: dateTimeString('Updated ISO 8601 start timestamp').optional(),
        end_time: dateTimeString(
          'Updated ISO 8601 end timestamp (must be on or after start_time)'
        ).optional(),
        metadata: metadataField('Updated JSON metadata object'),
      }),
      ['label', 'value', 'entry_md', 'start_time', 'end_time', 'metadata']
    ).refine(hasValidTimeOrder, { message: 'end_time must be on or after start_time' }),
    rest: {
      method: 'PATCH',
      aliasMethods: ['PUT'],
      path: '/api/entries',
      source: 'body',
    },
    openapi: {
      responseDescription: 'Updated entry',
      responseSchema: { $ref: '#/components/schemas/Entry' },
    },
    execute: async (input, ctx) =>
      updateEntry(ctx.supabase, {
        entry_id: input.entry_id,
        label: input.label,
        value: input.value,
        entry_md: input.entry_md,
        start_time: input.start_time,
        end_time: input.end_time,
        metadata: input.metadata,
      }),
  }),

  defineOperation({
    name: 'delete_entry',
    operationId: 'deleteEntry',
    summary: 'Delete an entry owned by the authenticated user',
    description: 'Delete an existing entry created by the current user.',
    input: z.object({
      entry_id: uuidField('UUID of the entry to delete'),
    }),
    rest: { method: 'DELETE', path: '/api/entries', source: 'body' },
    openapi: deleteResultSchema('Deleted entry confirmation'),
    execute: async (input, ctx) => deleteEntry(ctx.supabase, input.entry_id),
  }),
];

export const OPERATION_BY_NAME: ReadonlyMap<string, OperationDef> = new Map(
  OPERATIONS.map((op) => [op.name, op])
);
