type Tokens = { access: string; refresh: string };

type Session = {
  originalAccess: string;
  tokens: Tokens;
  renewal: Promise<boolean> | null;
  closing: boolean;
};

let currentSession: Session | null = null;

export function beginApiSession(tokens: Tokens) {
  currentSession = {
    originalAccess: tokens.access,
    tokens,
    renewal: null,
    closing: false,
  };
}

function renew(session: Session): Promise<boolean> {
  if (session.renewal) return session.renewal;

  session.renewal = (async () => {
    const response = await fetch("/api/auth/refresh/", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ refresh: session.tokens.refresh }),
      signal: AbortSignal.timeout(15000),
    });

    if (!response.ok) {
      if (response.status === 400 || response.status === 401) return false;
      throw new Error("O serviço de renovação está indisponível.");
    }

    const data = (await response.json()) as Partial<Tokens>;
    if (!data.access || !data.refresh) {
      throw new Error("O servidor retornou uma sessão incompleta.");
    }

    session.tokens = { access: data.access, refresh: data.refresh };
    return true;
  })().finally(() => {
    session.renewal = null;
  });

  return session.renewal;
}

export async function authenticatedFetch(path: string, init: RequestInit) {
  const url = new URL(path, window.location.origin);
  if (url.origin !== window.location.origin || !url.pathname.startsWith("/api/")) {
    throw new Error("Endereço da API inválido.");
  }

  const session = currentSession;
  const headers = new Headers(init.headers);

  if (
    !session ||
    session.closing ||
    headers.get("Authorization") !== `Bearer ${session.originalAccess}`
  ) {
    throw new Error("A sessão não está disponível. Entre novamente.");
  }

  function send(access: string) {
    headers.set("Authorization", `Bearer ${access}`);
    return fetch(url, { ...init, headers });
  }

  const access = session.tokens.access;
  const response = await send(access);

  if (response.status !== 401 || session.closing || currentSession !== session) {
    return response;
  }

  init.signal?.throwIfAborted();

  if (session.tokens.access === access && !(await renew(session))) {
    return response;
  }

  init.signal?.throwIfAborted();
  if (session.closing || currentSession !== session) return response;

  return send(session.tokens.access);
}

export async function endApiSession() {
  const session = currentSession;
  if (!session) return;
  session.closing = true;

  function logout(tokens: Tokens) {
    return fetch("/api/auth/logout/", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${tokens.access}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ refresh: tokens.refresh }),
      signal: AbortSignal.timeout(15000),
    });
  }

  try {
    await session.renewal;
    let response = await logout(session.tokens);
    if (response.status === 401 && (await renew(session))) {
      response = await logout(session.tokens);
    }
    if (!response.ok) throw new Error("Falha ao encerrar a sessão.");
  } finally {
    if (currentSession === session) currentSession = null;
  }
}

