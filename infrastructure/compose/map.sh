#!/bin/sh
# Makes the map of this instance (ADR-0027): a cut of the OpenStreetMap basemap of Protomaps, a style, the fonts and the
# icons, all served by the instance itself, so nobody else sees which places its users look at.
#   cd infrastructure/compose && sh map.sh                        # Italy, about 2.3 GB on the disk
#   MAP_BBOX=5.9,45.8,10.5,47.8 MAP_MAXZOOM=14 sh map.sh          # west,south,east,north
# Then start the stack with -f docker-compose.map.yml. Run it again, now and then, for a newer map: the old one is
# served until the new one is complete. Each more level of zoom doubles the size, and 14 is enough to read a path.
set -eu
cd "$(dirname "$0")"

bbox="${MAP_BBOX:-6.6,35.4,18.6,47.1}"
maxzoom="${MAP_MAXZOOM:-14}"
lang="${MAP_LANG:-it}"
value() { sed -n "s/^$1=//p" .env | tail -n 1; }
[ -f .env ] || { echo "no .env here: run init-env.sh first" >&2; exit 1; }
domain=$(value AVERYN_DOMAIN)
origin=$(value WEB_ORIGIN)
port=$(value WEB_PORT)
if [ -n "$domain" ]; then origin="https://$domain"; else origin="${origin:-http://localhost:${port:-8082}}"; fi

mkdir -p map/new
chmod 755 map map/new
# The newest build of the last week, the assets and the style, from the packages named in map-style.mjs.
docker run --rm -v "$PWD/map-style.mjs:/w/map-style.mjs:ro" -v "$PWD/map/new:/out" -w /w \
  -e ORIGIN="$origin" -e MAXZOOM="$maxzoom" -e MAP_LANG="$lang" node:24-alpine sh -c \
  'npm install --silent --no-save --ignore-scripts @protomaps/basemaps@5.7.2 && node map-style.mjs'
docker run --rm -v "$PWD/map/new:/out" protomaps/go-pmtiles:v1.31.2 \
  extract "$(cat map/new/build.url)" /out/map.pmtiles "--bbox=$bbox" "--maxzoom=$maxzoom"
docker run --rm -v "$PWD/map/new:/out:ro" protomaps/go-pmtiles:v1.31.2 verify /out/map.pmtiles
# The containers above write as root. The new map takes the place of the old one only now.
docker run --rm -v "$PWD/map:/map" alpine sh -c \
  'rm -rf /map/live && mv /map/new /map/live && chmod -R a+rX /map/live'

if [ -z "$(value AVERYN_MAP_STYLE_URL)" ]; then
  printf '\n# The map of this instance (map.sh)\nAVERYN_MAP_STYLE_URL=%s/tiles/style.json\n' "$origin" >> .env
fi
echo "map ready: $(du -sh map/live | cut -f1); start the stack with -f docker-compose.map.yml, or restart tiles and web"
