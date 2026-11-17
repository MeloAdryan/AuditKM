import { useEffect, useRef, useState } from "react";
import * as L from "leaflet";
import "leaflet/dist/leaflet.css";
import "./TripMap.css";
import { authenticatedFetch } from "../services/authSession";

type Point = {
  latitude: string;
  longitude: string;
  recorded_at: string;
};

type AssessedPoint = Point & {
  assessment: "WITHIN_TOLERANCE" | "POSSIBLE_DEVIATION" | "INDETERMINATE";
};

export type Comparison = {
  status: "COMPARED";
  reference_id: number;
  reference_trip_id: number;
  reference_segments: [Point, Point][];
  outbound_points: AssessedPoint[];
  deviation_tolerance_m: number;
  max_accuracy_m: number;
  max_gap_seconds: number;
  gps_km: number | null;
  odometer_km: number | null;
  gps_coverage: "ESTIMATED" | "PARTIAL";
  km_difference: number | null;
};

const messages: Record<string, string> = {
  TRIP_NOT_COMPLETED: "Finalize a viagem para comparar o percurso.",
  NO_PLACE_REFERENCE: "A viagem precisa de origem e destino cadastrados.",
  NO_REFERENCE:
    "Ainda não há referência aprovada de outra viagem para este percurso.",
  NO_OBSERVED_OUTBOUND:
    "A comparação precisa de saída observada e chegada confirmada.",
  INSUFFICIENT_REFERENCE:
    "A referência tem poucos pontos adequados para comparação.",
  TRACK_TOO_LARGE: "O percurso ultrapassa o limite desta visualização.",
};

const colors = {
  WITHIN_TOLERANCE: "#078b83",
  POSSIBLE_DEVIATION: "#b42318",
  INDETERMINATE: "#667085",
};

function coordinates(point: Point): L.LatLngTuple {
  return [Number(point.latitude), Number(point.longitude)];
}

export function ComparisonMap({
  data,
  showLayerControls = false,
}: {
  data: Comparison;
  showLayerControls?: boolean;
}) {
  const container = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!container.current) return;

    const map = L.map(container.current, { scrollWheelZoom: false });
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution:
        '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);

    const bounds = L.latLngBounds([]);
    const reference = L.layerGroup().addTo(map);
    const recorded = L.layerGroup().addTo(map);
    const deviations = L.layerGroup().addTo(map);
    for (const segment of data.reference_segments) {
      const line = segment.map(coordinates);
      L.polyline(line, { color: "#2459a9", weight: 5, dashArray: "7 6" }).addTo(
        reference,
      );
      line.forEach((position) => bounds.extend(position));
    }

    let previous: AssessedPoint | undefined;
    for (const point of data.outbound_points) {
      const position = coordinates(point);
      const color = colors[point.assessment];
      bounds.extend(position);
      L.circleMarker(position, { radius: 4, color, fillOpacity: 0.85 }).addTo(
        point.assessment === "POSSIBLE_DEVIATION" ? deviations : recorded,
      );

      if (previous) {
        const gap =
          (Date.parse(point.recorded_at) - Date.parse(previous.recorded_at)) /
          1000;
        if (gap > 0 && gap <= data.max_gap_seconds) {
          const segmentColor =
            previous.assessment === point.assessment
              ? color
              : colors.INDETERMINATE;
          L.polyline([coordinates(previous), position], {
            color: segmentColor,
            weight: 3,
          }).addTo(segmentColor === colors.POSSIBLE_DEVIATION ? deviations : recorded);
        }
      }

      previous = point;
    }

    if (bounds.isValid()) {
      map.fitBounds(bounds, { padding: [20, 20], maxZoom: 17 });
    } else {
      map.setView([0, 0], 2);
    }
    if (showLayerControls) {
      L.control.layers({}, {
        "Rota de referência": reference,
        "Percurso GPS": recorded,
        "Possíveis divergências": deviations,
      }).addTo(map);
    }
    const observer = new ResizeObserver(() => map.invalidateSize());
    observer.observe(container.current);
    return () => {
      observer.disconnect();
      map.remove();
    };
  }, [data, showLayerControls]);

  return (
    <div
      ref={container}
      className="trip-map-canvas"
      role="region"
      aria-label="Mapa comparativo da ida"
    />
  );
}

function km(value: number | null): string {
  return value === null
    ? "Indisponível"
    : `${value.toLocaleString("pt-BR")} km`;
}

export default function RouteComparisonPanel({
  tripId,
  accessToken,
}: {
  tripId: number;
  accessToken: string;
}) {
  const [data, setData] = useState<Comparison | null>(null);
  const [message, setMessage] = useState("");
  const [loading, setLoading] = useState(false);
  const pending = useRef(false);

  async function load() {
    if (pending.current) return;
    pending.current = true;
    setLoading(true);
    setData(null);
    setMessage("");

    try {
      const response = await authenticatedFetch(
        `/api/trips/${tripId}/route-comparison/`,
        {
          headers: { Authorization: `Bearer ${accessToken}` },
          signal: AbortSignal.timeout(30_000),
        },
      );
      if (!response.ok)
        throw new Error(
          `Falha ao consultar a comparação (HTTP ${response.status}).`,
        );

      const result = (await response.json()) as Comparison | { status: string };
      if (result.status === "COMPARED" && "reference_id" in result) {
        setData(result);
      } else {
        setMessage(messages[result.status] ?? "Comparação indisponível.");
      }
    } catch (error) {
      setMessage(
        error instanceof Error
          ? error.message
          : "Falha ao consultar a comparação.",
      );
    } finally {
      pending.current = false;
      setLoading(false);
    }
  }

  return (
    <section className="trip-map-section" aria-label="Comparação da ida">
      <div className="trip-map-heading">
        <h5>Comparação da ida</h5>
        <button
          className="trip-button"
          type="button"
          disabled={loading}
          onClick={() => void load()}
        >
          {loading
            ? "Comparando…"
            : data
              ? "Atualizar comparação"
              : "Comparar com referência"}
        </button>
      </div>
      {message && <p role="status">{message}</p>}
      {data && (
        <>
          <p>
            Referência #{data.reference_id} · Viagem #{data.reference_trip_id}
          </p>
          <ComparisonMap data={data} />
          <p>
            Azul tracejado: referência · Verde: dentro da tolerância · Vermelho:
            possível divergência · Cinza: indeterminado
          </p>
          <p>
            Tolerância de desvio: {data.deviation_tolerance_m} m · Margem máxima
            para avaliar pontos: {data.max_accuracy_m} m
          </p>
          <p>
            Distância GPS da viagem (
            {data.gps_coverage === "PARTIAL" ? "cobertura parcial" : "estimada"}
            ): {km(data.gps_km)}
          </p>
          <p>Distância pelo hodômetro: {km(data.odometer_km)}</p>
          <p>
            Diferença estimada (GPS menos hodômetro): {km(data.km_difference)}
          </p>
        </>
      )}
    </section>
  );
}
