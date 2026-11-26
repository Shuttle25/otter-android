# Map assets: sources and licences

Downloaded once (2026-11-26) from OpenFreeMap and bundled in the APK (D144). The app never fetches them again: the
style points only at `asset://` sprites and at the fake host `tiles.otter.invalid`: the app answers its map pieces from
its own node (`tiles.get`, D141) and its glyph ranges from these bundled files (an unbundled range is answered empty).

| File | Source | Licence |
|---|---|---|
| `style.json` | OpenFreeMap "liberty" style (`https://tiles.openfreemap.org/styles/liberty`), changed: one vector source (`tiles.otter.invalid`, maxzoom 14), the Natural Earth raster source and its layer removed, glyphs from `tiles.otter.invalid/glyphs`, `asset://` sprites | MIT (OpenFreeMap styles); code BSD 3-Clause, design CC BY 4.0 (OSM Liberty / OSM Bright / OpenMapTiles) |
| `sprites/liberty*.json`, `sprites/liberty*.png` | OpenFreeMap sprites `ofm_f384/ofm` (PNG metadata chunks removed) | Maki icons CC0 1.0; right arrow public domain |
| `glyphs/Noto Sans {Regular,Bold,Italic}/{0-255,256-511,1024-1279,8192-8447,8448-8703}.pbf` | OpenFreeMap fonts (Latin, Latin Extended, Cyrillic, General Punctuation, Letterlike Symbols) | Noto Sans: SIL Open Font License 1.1 |

Map data in the tiles: © OpenStreetMap contributors, Open Database License (ODbL) 1.0. Every map shows
«© OpenMapTiles © OpenStreetMap».

## OpenFreeMap styles (MIT)

Copyright (c) 2023 Zsolt Ero

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit
persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## OSM Liberty / OSM Bright style code (BSD 3-Clause)

Copyright (c) 2014, Mapbox; modifications by the OSM Liberty (Maputnik) and OpenMapTiles contributors.
All rights reserved.

Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
following conditions are met:

- Redistributions of source code must retain the above copyright notice, this list of conditions and the following
  disclaimer.
- Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following
  disclaimer in the documentation and/or other materials provided with the distribution.
- Neither the name of Mapbox nor the names of its contributors may be used to endorse or promote products derived from
  this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES,
INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

## Style design (CC BY 4.0)

The map design derives from OpenMapTiles (https://openmaptiles.org), licensed under Creative Commons Attribution 4.0
International (https://creativecommons.org/licenses/by/4.0/), which derives from OSM Bright (Mapbox, CC BY 3.0).
Credit: © OpenMapTiles © OpenStreetMap contributors.

## Icons

Maki POI icons (Mapbox): CC0 1.0 Universal (https://creativecommons.org/publicdomain/zero/1.0/). The right arrow is
derived from a public-domain Wikimedia Commons image.

## Noto Sans (SIL Open Font License 1.1)

Copyright 2012 Google Inc. All Rights Reserved. Noto is a trademark of Google Inc.

This Font Software is licensed under the SIL Open Font License, Version 1.1
(https://openfontlicense.org/open-font-license-official-text/). The glyph ranges here are converted subsets
(signed-distance-field `.pbf`), redistributed under the same licence; they are not sold on their own.
