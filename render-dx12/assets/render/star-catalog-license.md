# Hipparcos star catalog provenance

## Source and terms

- Catalog: **The Hipparcos and Tycho Catalogues (ESA 1997), Hipparcos Main Catalogue, CDS/VizieR I/239/hip_main**.
- Canonical input: https://cdsarc.cds.unistra.fr/ftp/cats/I/239/hip_main.dat
- Canonical ReadMe: https://cdsarc.cds.unistra.fr/ftp/cats/I/239/ReadMe
- Retrieved from the official Harvard VizieR mirror: https://vizier.cfa.harvard.edu/ftp/cats/I/239/hip_main.dat and https://vizier.cfa.harvard.edu/ftp/cats/I/239/ReadMe
- Access date: **2026-11-04** (Europe/Samara).
- ESA terms and catalog description: https://www.cosmos.esa.int/web/hipparcos/catalogues
- License: **Creative Commons Attribution-NonCommercial 3.0 IGO (CC BY-NC 3.0 IGO)**, https://creativecommons.org/licenses/by-nc/3.0/igo/
- Required credit: **Credit: ESA**. Reference: ESA, 1997, *The Hipparcos and Tycho Catalogues*, ESA SP-1200.

## Conversion

The original fixed-width input contains 118,218 records. Field offsets were checked against the official ReadMe: HIP H1, Vmag H5, RAdeg H8, DEdeg H9, Plx H11, e_Plx H16, and B-V H37. Positions retain the catalog's ICRS coordinates at epoch J1991.25; no proper-motion propagation or random values are applied.

Selected CSV fields: `id`, `ra_deg`, `dec_deg`, `parallax_mas`, `magnitude`, `color_index`. Records require finite values, positive parallax and error, and **parallax/error >= 5**. The converter first selects up to 5,000 nearest records by descending parallax, then fills the remainder by ascending Johnson V magnitude, with a total limit of 120,000 and deterministic HIP-number ordering.

```bash
python tools/star_catalog.py tools/input/hip_main.dat render-lwjgl/src/main/resources/render/stars.csv --limit 120000 --nearest 5000
```

Result: **accepted=49,454; rejected=68,764**. CSV validation confirmed the exact six-column header, unique IDs, finite values, coordinate bounds, positive parallax, consistent column counts, and 186 records with empty B-V.

## SHA-256

- `tools/input/hip_main.dat`: `58ceabb104d647160d9437ce6e513a02a036bb4ad9f8879a5a22fd52943616e0`
- `render-lwjgl/src/main/resources/render/stars.csv`: `1b1298caed490ca2c0fa27a79e3e79b1707394a942efaf5648602a6e157a9428`
