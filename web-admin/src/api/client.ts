export class ApiError extends Error {
  status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export class AuthExpiredError extends ApiError {
  constructor(message = "登录已过期，请重新登录") {
    super(401, message);
  }
}

function parseErrorMessage(rawText: string): string {
  if (!rawText) {
    return "请求失败";
  }

  try {
    const parsed = JSON.parse(rawText) as { message?: string; error?: string };
    return parsed.message ?? parsed.error ?? rawText;
  } catch {
    return rawText;
  }
}

export async function requestJson<T>(
  path: string,
  options: RequestInit & { token?: string } = {}
): Promise<T> {
  const headers = new Headers(options.headers);
  headers.set("Accept", "application/json");

  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  if (options.token) {
    headers.set("Authorization", `Bearer ${options.token}`);
  }

  const response = await fetch(path, {
    ...options,
    headers,
  });

  const text = await response.text();

  if (!response.ok) {
    const message = parseErrorMessage(text);
    if (response.status === 401) {
      throw new AuthExpiredError(message);
    }
    throw new ApiError(response.status, message);
  }

  if (!text) {
    return {} as T;
  }

  return JSON.parse(text) as T;
}
