import { useEffect, useState } from "react";
import type { FormEvent } from "react";
import { authenticatedFetch } from "../services/authSession";
import { RouteCanvas } from "./TripMap";
import { ComparisonMap } from "./RouteComparisonPanel";
import type { Comparison } from "./RouteComparisonPanel";
import TripPhotos from "./TripPhotos";
import "./TripAuditPanel.css";

type ReportSummary = {
  version: number;
  generated_at: string;
  generated_by: string;
  received_points: number;
  has_new_points: boolean;
};

type Report = ReportSummary & {
  justification: string;
  snapshot: {
    origin: string;
    destination: string;
    vehicle_plate: string;
    driver: string;
    start_km: number | null;
    end_km: number | null;
    odometer_km: number | null;
    started_at: string | null;
    ended_at: string | null;
    progress: Record<string, string | null>;
    track_omitted: boolean;
    track: Parameters<typeof RouteCanvas>[0]["points"];
    comparison: Comparison | { status: string };
  };
};

type History = { results: ReportSummary[]; next: string | null };

function formatDate(value: string | null | undefined) {
  return value ? new Date(value).toLocaleString("pt-BR", { timeZone: "America/Sao_Paulo" }) : "Não registrado";
}

function km(value: number | null) {
  return value === null
    ? "Não informado"
    : `${value.toLocaleString("pt-BR")} km`;
}

function ReportDetail({
  report,
  tripId,
  accessToken,
}: {
  report: Report;
  tripId: number;
  accessToken: string;
}) {
  const snapshot = report.snapshot;
  const comparison = snapshot.comparison;
  const compared =
    comparison.status === "COMPARED" && "reference_id" in comparison;
  const deviationCount = compared
    ? comparison.outbound_points.filter(
        (point) => point.assessment === "POSSIBLE_DEVIATION",
      ).length
    : null;

  return (
    <article className="audit-report">
      <header className="audit-report-header">
        <div>
          <p className="audit-version">Viagem #{tripId} · Versão {report.version}</p>
          <h3>{snapshot.origin} → {snapshot.destination}</h3>
          <p>{snapshot.driver} · Veículo {snapshot.vehicle_plate}</p>
          <p>Gerado em {formatDate(report.generated_at)} por {report.generated_by}</p>
        </div>
        <span className="audit-status" data-review={!!deviationCount}>
          {compared ? (deviationCount ? "Possível divergência" : "Nenhum ponto sinalizado") : "Sem comparação"}
        </span>
      </header>
      <dl className="audit-metrics">
        <div><dt>Hodômetro</dt><dd>{km(snapshot.odometer_km)}</dd><small>{km(snapshot.start_km)} → {km(snapshot.end_km)}</small></div>
        <div><dt>Distância estimada por GPS</dt><dd>{compared ? km(comparison.gps_km) : "Não disponível"}</dd><small>{compared && comparison.gps_coverage === "PARTIAL" ? "Cobertura parcial" : "Percurso completo da viagem"}</small></div>
        <div><dt>GPS menos hodômetro</dt><dd>{compared ? km(comparison.km_difference) : "Não disponível"}</dd></div>
        <div><dt>Pontos recebidos</dt><dd>{report.received_points.toLocaleString("pt-BR")}</dd><small>Pendentes no celular: desconhecido</small></div>
      </dl>
      {report.has_new_points && (
        <p className="audit-notice">Os pontos da viagem mudaram. Gere uma nova versão para atualizar a análise.</p>
      )}
      <div className="audit-body">
        <div className="audit-maps">
      {snapshot.track.length > 0 && (
        <>
          <h5>Percurso registrado nesta versão</h5>
          <RouteCanvas points={snapshot.track} />
        </>
      )}
      {snapshot.track_omitted && (
        <p>O percurso excedeu o limite de pontos do relatório.</p>
      )}
      {compared ? (
        <>
          <h5>Comparação da ida · Referência #{comparison.reference_id}</h5>
          <p>
            {deviationCount} pontos com possível divergência. Azul: referência.
            Vermelho: possível desvio. Cinza: indeterminado.
          </p>
          <ComparisonMap data={comparison} showLayerControls />
        </>
      ) : (
        <p>Comparação indisponível nesta versão.</p>
      )}

        </div>
        <div className="audit-evidence">
          <h4>Etapas da viagem</h4>
          <dl className="audit-timeline">
            <div><dt>Início</dt><dd>{formatDate(snapshot.started_at)}</dd></div>
            <div><dt>Saída da origem</dt><dd>{formatDate(snapshot.progress.departed_at)}</dd></div>
            <div><dt>Chegada ao destino</dt><dd>{formatDate(snapshot.progress.arrived_at)}</dd></div>
            <div><dt>Retorno à origem</dt><dd>{formatDate(snapshot.progress.returned_at)}</dd></div>
            <div><dt>Finalização</dt><dd>{formatDate(snapshot.ended_at)}</dd></div>
          </dl>
          <small>Horários de Brasília</small>
          <TripPhotos
            tripId={tripId}
            accessToken={accessToken}
            photoBase={`/api/trips/${tripId}/audit-reports/${report.version}/photos`}
          />
          {report.justification && (
            <div className="audit-notice">
              <h4>Justificativa do gestor</h4>
              <p>{report.justification}</p>
            </div>
          )}
        </div>
      </div>
    </article>
  );
}

export default function TripAuditPanel({
  tripId,
  accessToken,
}: {
  tripId: number;
  accessToken: string;
}) {
  const [history, setHistory] = useState<History | null>(null);
  const [page, setPage] = useState(1);
  const [revision, setRevision] = useState(0);
  const [selectedVersion, setSelectedVersion] = useState<number | null>(null);
  const [report, setReport] = useState<Report | null>(null);
  const [justification, setJustification] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const endpoint = `/api/trips/${tripId}/audit-reports/`;

  useEffect(() => {
    const controller = new AbortController();

    authenticatedFetch(`${endpoint}?page=${page}`, {
      headers: { Authorization: `Bearer ${accessToken}` },
      signal: controller.signal,
    })
      .then(async (response) => {
        if (!response.ok)
          throw new Error("Não foi possível carregar o histórico.");
        const data = (await response.json()) as History;
        if (!controller.signal.aborted) setHistory(data);
      })
      .catch(() => {
        if (!controller.signal.aborted)
          setError("Não foi possível carregar o histórico.");
      });

    return () => controller.abort();
  }, [accessToken, endpoint, page, revision]);

  useEffect(() => {
    if (selectedVersion === null) return;

    const controller = new AbortController();
    authenticatedFetch(`${endpoint}${selectedVersion}/`, {
      headers: { Authorization: `Bearer ${accessToken}` },
      signal: controller.signal,
    })
      .then(async (response) => {
        if (!response.ok)
          throw new Error("Não foi possível abrir esta versão.");
        const data = (await response.json()) as Report;
        if (!controller.signal.aborted) setReport(data);
      })
      .catch(() => {
        if (!controller.signal.aborted)
          setError("Não foi possível abrir esta versão.");
      });

    return () => controller.abort();
  }, [accessToken, endpoint, selectedVersion, revision]);

  async function generate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;

    setSaving(true);
    setError("");

    try {
      const response = await authenticatedFetch(endpoint, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${accessToken}`,
          "Content-Type": "application/json",
        },
        signal: AbortSignal.timeout(30_000),
        body: JSON.stringify({ justification }),
      });
      if (!response.ok)
        throw new Error(`Falha ao gerar relatório (HTTP ${response.status}).`);

      const result = (await response.json()) as Report;
      setJustification("");
      setPage(1);
      setSelectedVersion(result.version);
      setReport(result);
      setRevision((value) => value + 1);
    } catch (failure) {
      setError(
        failure instanceof Error
          ? failure.message
          : "Não foi possível gerar o relatório.",
      );
    } finally {
      setSaving(false);
    }
  }

  return (
    <section className="trip-map-section audit-panel" aria-label="Relatórios de auditoria">
      <h5>Relatórios de auditoria</h5>
      <form className="audit-form" onSubmit={(event) => void generate(event)}>
        <label htmlFor={`audit-note-${tripId}`}>
          Justificativa do gestor (opcional)
        </label>
        <textarea
          id={`audit-note-${tripId}`}
          value={justification}
          onChange={(event) => setJustification(event.target.value)}
          maxLength={2000}
          disabled={saving}
          rows={3}
        />
        <button type="submit" className="trip-button" disabled={saving}>
          {saving ? "Gerando…" : "Gerar versão do relatório"}
        </button>
      </form>

      {error && (
        <p className="error-message" role="alert">
          {error}
        </p>
      )}
      {!history && !error && <p role="status">Carregando histórico…</p>}
      {history?.results.length === 0 && <p>Nenhum relatório gerado.</p>}
      {!!history?.results.length && (
        <ul className="audit-history" aria-label="Versões do relatório">
          {history.results.map((entry) => (
            <li key={entry.version}>
              <button
                type="button"
                className="trip-button"
                aria-pressed={selectedVersion === entry.version}
                disabled={saving}
                onClick={() => {
                  if (selectedVersion === entry.version && report) return;
                  setError("");
                  setReport(null);
                  setSelectedVersion(entry.version);
                  setRevision((value) => value + 1);
                }}
              >
                Versão {entry.version} · {formatDate(entry.generated_at)} ·{" "}
                {entry.received_points} pontos
              </button>
            </li>
          ))}
        </ul>
      )}
      {history && (page > 1 || history.next) && (
        <nav className="audit-pagination" aria-label="Páginas de relatórios">
          <button
            type="button"
            className="trip-button"
            disabled={page === 1 || saving}
            onClick={() => {
              setHistory(null);
              setPage(page - 1);
            }}
          >
            Anterior
          </button>
          <button
            type="button"
            className="trip-button"
            disabled={!history.next || saving}
            onClick={() => {
              setHistory(null);
              setPage(page + 1);
            }}
          >
            Próxima
          </button>
        </nav>
      )}
      {selectedVersion !== null && !report && !error && (
        <p role="status">Carregando versão…</p>
      )}
      {report && (
        <ReportDetail
          key={report.version}
          report={report}
          tripId={tripId}
          accessToken={accessToken}
        />
      )}
    </section>
  );
}
