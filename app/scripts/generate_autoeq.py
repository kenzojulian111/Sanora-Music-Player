"""Refresh pinned AutoEq assets: python app/scripts/generate_autoeq.py (stdlib, Python 3.10+).

The generated files ship with the app; ordinary Gradle builds require no network.
Rows: [model, source index, optional [preamp, [shape, Hz, dB, Q], ...]].
"""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import re
from urllib.parse import quote, unquote
from urllib.request import urlopen

REVISION = '7ae0f56d53074872b028649617a22bbb4232feb7'
PROJECT = 'https://github.com/jaakkopasanen/AutoEq'
ROOT = f'https://raw.githubusercontent.com/jaakkopasanen/AutoEq/{REVISION}/'
ASSETS = Path(__file__).resolve().parents[1] / 'src/main/assets'
BUNDLED = set("""7Hz Salnotes Zero|7Hz Salnotes Zero 2|AKG K371|Apple AirPods Max|Apple AirPods Pro|
Apple Airpods Pro 2|Audio-Technica ATH-M50x|Beyerdynamic DT 770 Pro|BLON BL-03|Bose QuietComfort 35 II|
Etymotic ER2XR|FiiO FH3|HIFIMAN Sundara|KZ ZS10 Pro|KZ ZSN Pro X|Moondrop Aria|Moondrop Aria 2|
Samsung Galaxy Buds|Samsung Galaxy Buds FE|Samsung Galaxy Buds Pro|Samsung Galaxy Buds2 Pro|
Samsung Galaxy Buds3 Pro|Sennheiser HD 560S|Sennheiser HD 600|Sennheiser HD 650|Sennheiser HD 6XX|
Sennheiser HD 800 S|Sennheiser IE 600|Sony WF-1000XM3|Sony WF-1000XM4|Sony WF-1000XM5|
Sony WH-1000XM3|Sony WH-1000XM4|Sony WH-1000XM5|TANGZU Wan'er S.G|Tin HiFi T2|Truthear Gate|
Truthear Hexa|Truthear Hola|Truthear Nova|Truthear x Crinacle Zero|Truthear x Crinacle Zero RED"""
              .replace('\n', '').split('|'))


def fetch(path):
    with urlopen(ROOT + quote(path, safe='/'), timeout=25) as response:
        return response.read().decode('utf-8-sig')


def preset(path):
    name = path.split('/')[-1]
    lines = fetch(f'results/{path}/{name} ParametricEQ.txt').strip().splitlines()
    pre = re.fullmatch(r'Preamp: (\S+) dB', lines[0])
    if not pre or not -300 <= float(pre[1]) <= 0 or not 1 <= len(lines) - 1 <= 15:
        raise ValueError(name)
    result = [float(pre[1])]
    for line in lines[1:]:
        band = re.fullmatch(r'Filter +\d+: ON (PK|LSC|HSC) Fc +(\S+) Hz Gain +(\S+) dB Q +(\S+)', line)
        if not band:
            raise ValueError(f'{name}: {line}')
        hz, db, q = map(float, band.groups()[1:])
        if not (20 <= hz <= 20000 and -15 <= db <= 15 and 0.1 <= q <= 16):
            raise ValueError(f'{name}: {line}')
        result.append([band[1], int(hz) if hz.is_integer() else hz, db, q])
    return result


def main():
    index = fetch('results/README.md')
    license_text = fetch('LICENSE').strip()
    if not license_text.startswith('MIT License'):
        raise ValueError('Review upstream license')
    aliases = {}
    for line in fetch('dbtools/manufacturers.tsv').splitlines():
        names = line.strip().split('\t')
        for alias in names:
            aliases[alias.casefold()] = names[0]
    brands, sources, rows = {}, [], {}
    for link in re.findall(r'^- \[.*\]\(\./(.+)\)\s*$', index, re.MULTILINE):
        path = unquote(link)
        source, name = path.rsplit('/', 1)
        words = name.casefold().split()
        # Longest matching manufacturer prefix, including aliases.
        brand = next((aliases[' '.join(words[:n])] for n in range(len(words), 0, -1)
                      if ' '.join(words[:n]) in aliases), 'Other')
        if source not in sources:
            sources.append(source)
        row = [name, sources.index(source)]
        brands.setdefault(brand, []).append(row)
        if name in BUNDLED:
            rows[path] = row
    if len(rows) != len(BUNDLED):
        raise ValueError(BUNDLED - {row[0] for row in rows.values()})
    with ThreadPoolExecutor(max_workers=5) as pool:
        for path, data in zip(rows, pool.map(preset, rows)):
            rows[path].append(data)
    data = {'schema': 1, 'revision': REVISION, 'sources': sources, 'brands': brands}
    (ASSETS / 'autoeq').mkdir(exist_ok=True)
    (ASSETS / 'licenses').mkdir(exist_ok=True)
    (ASSETS / 'autoeq/index.json').write_text(
        json.dumps(data, separators=(',', ':'), ensure_ascii=False, allow_nan=False) + '\n', encoding='utf-8')
    (ASSETS / 'licenses/autoeq.txt').write_text(
        f'AutoEq · {PROJECT}\nRevision: {REVISION}\n\n'
        'SONORA uses the recommended results index, manufacturer names and ParametricEQ settings. '
        'Measurement sources are credited per model. Additional presets and measurement curves '
        'are loaded from the same revision when requested.\n\n' + license_text + '\n', encoding='utf-8')
    print(f'{len(brands)} brands, {sum(map(len, brands.values()))} models, {len(rows)} bundled presets')


if __name__ == '__main__':
    main()
