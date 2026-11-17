import { authenticatedFetch } from "../services/authSession";
import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";

async function postTrip(
  path: string,
  accessToken: string,
  body: FormData | string,
) {
  const headers = new Headers({
    Authorization: `Bearer ${accessToken}`,
    Accept: "application/json",
  });

  if (typeof body === "string") {
    headers.set("Content-Type", "application/json");
  }

  const response = await authenticatedFetch(path, {
    method: "POST",
    headers,
    body,
  });

  const data = await response.json();

  if (!response.ok) {
    const message =
      typeof data.detail === "string"
        ? data.detail
        : JSON.stringify(data);

    throw new Error(message);
  }

  return data as { id: number };
}

type PlanningOption = {
  id: number;
  label: string;
};

function PlanningField({
  name,
  label,
  kind,
  accessToken,
}: {
  name: string;
  label: string;
  kind: "drivers" | "vehicles" | "places";
  accessToken: string;
}) {
  const [query, setQuery] = useState("");
  const [selected, setSelected] = useState<PlanningOption | null>(null);
  const [result, setResult] = useState<{
    query: string;
    options: PlanningOption[];
    error: string;
  } | null>(null);
  const search = query.trim();
  const searching = !selected && search.length >= 2;

  useEffect(() => {
    if (!searching) return;

    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      try {
        const params = new URLSearchParams({ kind, q: search });
        const response = await authenticatedFetch(
          `/api/trips/planning-options/?${params}`,
          {
            headers: { Authorization: `Bearer ${accessToken}` },
            signal: controller.signal,
          },
        );

        if (!response.ok) {
          throw new Error("Não foi possível consultar os cadastros.");
        }

        const options = (await response.json()) as PlanningOption[];
        if (!controller.signal.aborted) {
          setResult({ query: search, options, error: "" });
        }
      } catch {
        if (!controller.signal.aborted) {
          setResult({
            query: search,
            options: [],
            error: "Não foi possível consultar os cadastros.",
          });
        }
      }
    }, 250);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [accessToken, kind, search, searching]);

  const current = searching && result?.query === search ? result : null;

  return (
    <div className="form-field">
      <label htmlFor={`trip-plan-${name}`}>{label}</label>
      <div className="input-wrapper">
        <input
          id={`trip-plan-${name}`}
          name={`${name}_text`}
          value={query}
          maxLength={150}
          autoComplete="off"
          placeholder={kind === "vehicles" ? "Digite a placa ou o modelo" : "Digite o nome"}
          onChange={(event) => {
            setQuery(event.target.value);
            setSelected(null);
            setResult(null);
          }}
          required
        />
      </div>

      <input type="hidden" name={name} value={selected?.id ?? ""} />

      {searching && !current && <p role="status">Buscando…</p>}
      {current?.error && <p role="alert">{current.error}</p>}

      {current && !current.error && current.options.length === 0 && (
        <p role="status">Nenhum cadastro encontrado.</p>
      )}

      {current && current.options.length > 0 && (
        <ul aria-label={`Resultados para ${label}`}>
          {current.options.map((option) => (
            <li key={option.id}>
              <button
                className="trip-button"
                type="button"
                onClick={() => {
                  setSelected(option);
                  setQuery(option.label);
                  setResult(null);
                }}
              >
                {option.label}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}


export function TripPlanForm({
  accessToken,
  onCreated,
}: {
  accessToken: string;
  onCreated: (id: number) => void;
}) {
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [formRevision, setFormRevision] = useState(0);
  const busy = useRef(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy.current) return;

    const form = event.currentTarget;
    const fields = new FormData(form);
    const driver = Number(fields.get("driver"));
    const vehicle = Number(fields.get("vehicle"));
    const originPlace = Number(fields.get("origin_place"));
    const destinationPlace = Number(fields.get("destination_place"));
    const origin = String(fields.get("origin_place_text") ?? "").trim();
    const destination = String(
      fields.get("destination_place_text") ?? "",
    ).trim();

    if (!driver || !vehicle) {
      setError("Selecione o motorista e o veículo nos resultados da busca.");
      return;
    }

    if (!origin || !destination) {
      setError("Preencha a origem e o destino.");
      return;
    }

    if (Boolean(originPlace) !== Boolean(destinationPlace)) {
      setError(
        "Selecione os dois locais cadastrados ou digite os dois como texto.",
      );
      return;
    }

    const payload = {
      driver,
      vehicle,
      notes: String(fields.get("notes") ?? "").trim(),
      ...(originPlace && destinationPlace
        ? {
            origin_place: originPlace,
            destination_place: destinationPlace,
          }
        : { origin, destination }),
    };

    busy.current = true;
    setSaving(true);
    setError("");

    try {
      const trip = await postTrip(
        "/api/trips/",
        accessToken,
        JSON.stringify(payload),
      );
      form.reset();
      setFormRevision((value) => value + 1);
      onCreated(trip.id);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Falha ao criar viagem.");
    } finally {
      busy.current = false;
      setSaving(false);
    }
  }

  return (
    <details className="trip-map-section">
      <summary>Criar viagem</summary>

      <form onSubmit={submit}>
        <fieldset key={formRevision} disabled={saving}>
          <PlanningField name="driver" label="Motorista" kind="drivers" accessToken={accessToken} />
          <PlanningField name="vehicle" label="Veículo" kind="vehicles" accessToken={accessToken} />
          <PlanningField name="origin_place" label="Origem" kind="places" accessToken={accessToken} />
          <PlanningField name="destination_place" label="Destino" kind="places" accessToken={accessToken} />

          <div className="form-field">
            <label htmlFor="trip-plan-notes">Observações</label>
            <textarea id="trip-plan-notes" name="notes" />
          </div>

          {error && <p className="error-message" role="alert">{error}</p>}

          <button className="trip-button" type="submit">
            {saving ? "Criando…" : "Criar viagem"}
          </button>
        </fieldset>
      </form>
    </details>
  );
}

export function TripOdometerForm({
  tripId,
  accessToken,
  stage,
  minimumKm,
  onSaved,
  blocked = false,
  onSavingChange,
}: {
  tripId: number;
  accessToken: string;
  stage: "start" | "finish";
  minimumKm: number;
  onSaved: () => void;
  blocked?: boolean;
  onSavingChange?: (saving: boolean) => void;
}) {
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const busy = useRef(false);
  const starting = stage === "start";
  const prefix = starting ? "start" : "end";
  const title = starting ? "Iniciar viagem" : "Finalizar viagem";
  const inputId = `trip-${tripId}-${stage}`;

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (blocked || busy.current) return;

    const fields = new FormData(event.currentTarget);
    busy.current = true;
    setSaving(true);
    onSavingChange?.(true);
    setError("");

    try {
      await postTrip(`/api/trips/${tripId}/${stage}/`, accessToken, fields);
      onSaved();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Falha ao salvar viagem.");
    } finally {
      busy.current = false;
      setSaving(false);
      onSavingChange?.(false);
    }
  }

  return (
    <section className="trip-map-section" aria-label={title}>
      <h5>{title}</h5>

      {blocked && (
        <p>Pare a coleta e envie os pontos pendentes antes de finalizar.</p>
      )}

      <form onSubmit={submit}>
        <fieldset disabled={blocked || saving}>
          <div className="form-field">
            <label htmlFor={`${inputId}-km`}>
              {starting ? "Quilometragem inicial" : "Quilometragem final"}
            </label>
            <input
              id={`${inputId}-km`}
              name={`${prefix}_km`}
              type="number"
              min={minimumKm}
              step={1}
              required
            />
          </div>

          <div className="form-field">
            <label htmlFor={`${inputId}-photo`}>Foto do hodômetro</label>
            <input
              id={`${inputId}-photo`}
              name={`${prefix}_odometer_photo`}
              type="file"
              accept="image/jpeg,image/png"
              required
            />
          </div>

          {error && <p className="error-message" role="alert">{error}</p>}

          <button className="trip-button" type="submit">
            {saving ? "Salvando…" : title}
          </button>
        </fieldset>
      </form>
    </section>
  );
}



