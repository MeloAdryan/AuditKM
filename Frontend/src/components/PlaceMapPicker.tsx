import { useEffect, useRef } from "react";
import * as L from "leaflet";
import "leaflet/dist/leaflet.css";
import "./PlaceMapPicker.css";

export type PlaceCoordinates = {
  latitude: number;
  longitude: number;
};

type PlaceMapPickerProps = {
  value: PlaceCoordinates | null;
  radius: number;
  onChange: (value: PlaceCoordinates) => void;
};

export default function PlaceMapPicker({
  value,
  radius,
  onChange,
}: PlaceMapPickerProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<L.Map | null>(null);
  const selectionRef = useRef<L.LayerGroup | null>(null);
  const onChangeRef = useRef(onChange);

  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  useEffect(() => {
    if (!containerRef.current) return;

    const map = L.map(containerRef.current, {
      scrollWheelZoom: false,
    }).setView([-14, -51], 4);

    mapRef.current = map;

    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution:
        '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);

    selectionRef.current = L.layerGroup().addTo(map);

    map.on("click", (event: L.LeafletMouseEvent) => {
      onChangeRef.current({
        latitude: Number(event.latlng.lat.toFixed(7)),
        longitude: Number(
          Math.max(-180, Math.min(180, event.latlng.wrap().lng)).toFixed(7),
        ),
      });
    });

    const observer = new ResizeObserver(() => {
      map.invalidateSize();
    });

    observer.observe(containerRef.current);

    return () => {
      observer.disconnect();
      map.remove();
      mapRef.current = null;
      selectionRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    const selection = selectionRef.current;

    if (!map || !selection) return;

    selection.clearLayers();

    if (!value) return;

    const center: L.LatLngTuple = [value.latitude, value.longitude];

    L.circleMarker(center, {
      radius: 7,
      color: "#ffffff",
      weight: 2,
      fillColor: "#078b83",
      fillOpacity: 1,
    }).addTo(selection);

    if (Number.isFinite(radius) && radius >= 10 && radius <= 5000) {
      L.circle(center, {
        radius,
        color: "#078b83",
        weight: 2,
        fillColor: "#23cdbd",
        fillOpacity: 0.15,
        interactive: false,
      }).addTo(selection);
    }
  }, [value, radius]);

  function focusSelection() {
    if (!value || !mapRef.current) return;

    mapRef.current.setView([value.latitude, value.longitude], 16);
  }

  return (
    <div className="place-map-picker">
      <div className="place-map-toolbar">
        <p>Aproxime o mapa e clique para escolher o centro do local.</p>

        <button
          className="trip-button"
          type="button"
          disabled={!value}
          onClick={focusSelection}
        >
          Centralizar seleção
        </button>
      </div>

      <div
        ref={containerRef}
        className="place-picker-canvas"
        role="region"
        aria-label="Mapa para selecionar o centro do local"
      />

      <p className="place-map-caption" role="status">
        {value
          ? `Latitude: ${value.latitude.toFixed(7)} · Longitude: ${value.longitude.toFixed(7)}`
          : "Nenhuma coordenada selecionada."}
      </p>
    </div>
  );
}
