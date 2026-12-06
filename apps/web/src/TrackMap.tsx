import { useEffect, useRef } from 'react'
import type { GeoJSONSourceSpecification, Map as MapLibreMap } from 'maplibre-gl'
import type { Track } from './api'

/** The track on a map. The caller checks that the track has a line; the track never depends on the basemap. */
export function TrackMap({ track, mapStyleUrl }: { track: Track; mapStyleUrl: string }) {
  const mapElement = useRef<HTMLDivElement>(null)
  const line = track.geometry
  useEffect(() => {
    if (!line || !mapElement.current) return
    let map: MapLibreMap | undefined
    let disposed = false
    const lons = line.coordinates.flatMap((segment) => segment.map((point) => point[0]))
    const lats = line.coordinates.flatMap((segment) => segment.map((point) => point[1]))
    // maplibre-gl needs a browser (WebGL): load it on demand, which also keeps it out of the first bundle.
    // Its worker is a separate module that a bundler does not emit by itself: ship it as one file and point at it.
    void Promise.all([import('maplibre-gl'), import('maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url')]).then(
      ([maplibregl, worker]) => {
      maplibregl.setWorkerUrl(worker.default)
      if (disposed || !mapElement.current) return
      const created = new maplibregl.Map({
        container: mapElement.current,
        style: mapStyleUrl,
        bounds: [
          [Math.min(...lons), Math.min(...lats)],
          [Math.max(...lons), Math.max(...lats)],
        ],
        fitBoundsOptions: { padding: 40 },
      })
      map = created
      // As soon as the style is in, not on `load`: that waits for every tile and can come late (or never) on a slow
      // or failing tile host, and the track must not depend on the basemap.
      const addTrack = () => {
        if (created.getSource('track') || !created.isStyleLoaded()) return
        created.addSource('track', { type: 'geojson', data: track as GeoJSONSourceSpecification['data'] })
        created.addLayer({
          id: 'track',
          type: 'line',
          source: 'track',
          layout: { 'line-join': 'round', 'line-cap': 'round' },
          paint: { 'line-color': '#e4572e', 'line-width': 4 },
        })
      }
      created.on('styledata', addTrack)
      // A basemap that cannot be fetched (tile host down, blocked, offline) must not take the track with it:
      // fall back to an empty style once.
      let fellBack = false
      created.on('error', () => {
        if (fellBack || created.isStyleLoaded()) return
        fellBack = true
        created.setStyle({ version: 8, sources: {}, layers: [] })
      })
      },
    )
    return () => {
      disposed = true
      map?.remove()
    }
  }, [track, line, mapStyleUrl])
  return <div ref={mapElement} className="map" />
}
