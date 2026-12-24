// Run by map.sh in a container: the style of the map, its fonts and icons, and the address of the newest basemap build.
import { execFileSync } from 'node:child_process'
import { writeFileSync } from 'node:fs'
import { layers, namedFlavor } from '@protomaps/basemaps'

const { ORIGIN, MAXZOOM, MAP_LANG } = process.env

// The fonts (OFL) and icons that go with the style, at a fixed commit.
const ASSETS = '028c18f713baecad011301ff7a69acc39bcc2ae7'
const archive = await fetch(`https://codeload.github.com/protomaps/basemaps-assets/tar.gz/${ASSETS}`)
if (!archive.ok) throw new Error(`the assets answered ${archive.status}`)
writeFileSync('/tmp/assets.tgz', Buffer.from(await archive.arrayBuffer()))
const top = `basemaps-assets-${ASSETS}`
execFileSync('tar', ['xzf', '/tmp/assets.tgz', '-C', '/out', '--strip-components=1', `${top}/fonts`, `${top}/sprites`])

const style = {
  version: 8,
  // Absolute addresses: the apps read the style from outside the site.
  glyphs: `${ORIGIN}/tiles/fonts/{fontstack}/{range}.pbf`,
  sprite: `${ORIGIN}/tiles/sprites/v4/light`,
  sources: {
    protomaps: {
      type: 'vector',
      tiles: [`${ORIGIN}/tiles/map/{z}/{x}/{y}.mvt`],
      maxzoom: Number(MAXZOOM),
      attribution: '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap</a>',
    },
  },
  layers: layers('protomaps', namedFlavor('light'), { lang: MAP_LANG }),
}
writeFileSync('/out/style.json', JSON.stringify(style))

for (let days = 0; ; days++) {
  if (days > 7) throw new Error('no basemap build in the last week')
  const day = new Date(Date.now() - days * 86_400_000).toISOString().slice(0, 10).replaceAll('-', '')
  const url = `https://build.protomaps.com/${day}.pmtiles`
  if ((await fetch(url, { method: 'HEAD' })).ok) {
    writeFileSync('/out/build.url', url)
    break
  }
}
