export class AppError extends Error {
  readonly statusCode: number;

  constructor(statusCode: number, message: string) {
    super(message);
    this.name = 'AppError';
    this.statusCode = statusCode;
  }
}

interface PostgrestErrorLike {
  message: string;
  code?: string;
  status?: number;
}

/** Map PostgREST / Postgres error codes to appropriate HTTP status codes. */
export function throwSupabaseError(action: string, error: PostgrestErrorLike): never {
  const code = error.code || '';
  const msg = `${action}: ${error.message}`;

  if (code === 'PGRST116') {
    throw new AppError(404, msg);
  }
  if (code === '42501' || error.status === 403) {
    throw new AppError(403, msg);
  }
  if (code === '23505') {
    throw new AppError(409, msg);
  }
  if (code === '23503' || code === '23514' || code === '22P02' || code === '22007') {
    throw new AppError(400, msg);
  }
  if (code === 'P0001') {
    const lower = error.message.toLowerCase();
    if (lower.includes('not found')) {
      throw new AppError(404, msg);
    }
    if (lower.includes('already a member')) {
      throw new AppError(409, msg);
    }
    throw new AppError(400, msg);
  }

  throw new AppError(500, msg);
}
