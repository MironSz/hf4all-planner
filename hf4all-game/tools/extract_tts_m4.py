"""Extract the Module 4 (Exodus) card images and tiles from the publisher's Tabletop Simulator mod.

The artwork is (c) ION Game Design / Sierra Madre Games and is NOT stored in git (see ../.gitignore); this script recreates
the local files. How the cache was produced: the official High Frontier 4 All mod on the Steam Workshop (item 1904166818)
is a TTS save in BSON (a .bin file; copied here as .cache/tts/hf4all-official.json). `--decode` reads it and writes
.cache/tts/manifest.json (the Module 4 cards with their TTS notes, their deck sheets, the tiles and tokens) and urls.txt;
`--download` fetches the images that are missing from .cache/tts/img/ (the old akamaihd host of the mod is dead: the same
files are served by cdn.steamusercontent.com/ugc/<id>/<hash>/); with no option the sheets are cut:

    python tools/extract_tts_m4.py --decode [path/to/mod.bin]   # BSON -> manifest.json + urls.txt
    python tools/extract_tts_m4.py --download                   # missing images -> .cache/tts/img/
    python tools/extract_tts_m4.py                              # cut cards into assets/cards, tiles into assets/gfx

Output: assets/cards/<id>-<side>.jpg for every card of data/cards.js that has an `images` map with a TTS cell (contracts and
Exodus cards: sides f / r; Spaceborn Colonists: w / p; the Isobank cards), assets/gfx/m4-*.png for the tiles. The archive is only
read as data: nothing inside it is executed.
"""
import json
import os
import re
import struct
import sys
import urllib.request

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
GAME = os.path.dirname(HERE)
CACHE = os.path.join(GAME, '.cache', 'tts')
IMG = os.path.join(CACHE, 'img')
MOD = os.path.join(CACHE, 'hf4all-official.json')
MANIFEST = os.path.join(CACHE, 'manifest.json')
CARDS_OUT = os.path.join(GAME, 'assets', 'cards')
GFX_OUT = os.path.join(GAME, 'assets', 'gfx')
CARDS_JS = os.path.join(GAME, 'data', 'cards.js')
HOST = 'https://cdn.steamusercontent.com/ugc/%s/%s/'


# ---------------------------------------------------------------------------------------------- BSON (just what a TTS save uses)
def bson_doc(b, i, array=False):
    n = struct.unpack_from('<i', b, i)[0]
    end = i + n
    j = i + 4
    out = [] if array else {}
    while j < end - 1:
        t = b[j]
        j += 1
        k0 = b.index(b'\x00', j)
        key = b[j:k0].decode('utf-8', 'replace')
        j = k0 + 1
        if t == 0x01:
            v = struct.unpack_from('<d', b, j)[0]; j += 8
        elif t == 0x02:
            ln = struct.unpack_from('<i', b, j)[0]; v = b[j + 4:j + 4 + ln - 1].decode('utf-8', 'replace'); j += 4 + ln
        elif t == 0x03:
            v, j = bson_doc(b, j)
        elif t == 0x04:
            v, j = bson_doc(b, j, True)
        elif t == 0x05:
            ln = struct.unpack_from('<i', b, j)[0]; v = b[j + 5:j + 5 + ln]; j += 5 + ln
        elif t == 0x08:
            v = bool(b[j]); j += 1
        elif t == 0x0A:
            v = None
        elif t == 0x10:
            v = struct.unpack_from('<i', b, j)[0]; j += 4
        elif t == 0x12:
            v = struct.unpack_from('<q', b, j)[0]; j += 8
        else:
            raise ValueError('BSON type %x at %d' % (t, j))
        if array:
            out.append(v)
        else:
            out[key] = v
    return out, end


def file_of(url):
    """'https://.../ugc/<id>/<HASH>/' -> '<id>_<HASH>' (the cache file name)."""
    m = re.search(r'/ugc/(\d+)/([0-9A-F]+)', url or '')
    return '%s_%s' % (m.group(1), m.group(2)) if m else None


def decode(mod_path):
    b = open(mod_path, 'rb').read()
    doc, _ = bson_doc(b, 0)
    objs = []

    def walk(o):
        objs.append(o)
        for c in o.get('ContainedObjects', []) or []:
            walk(c)

    for o in doc['ObjectStates']:
        walk(o)

    def tags(o):
        t = o.get('Tags') or []
        return list(t.values()) if isinstance(t, dict) else t

    cards, tiles, decks = [], [], {}
    for o in objs:
        tg = tags(o)
        m4 = 'Module4' in tg or 'Module4' in str(o.get('Description', '')) or 'Module4' in str(o.get('GMNotes', ''))
        if o.get('Name') == 'Card' and m4:
            (_, cd), = o['CustomDeck'].items()
            key = file_of(cd['FaceURL'])
            decks[key] = {'face': key, 'back': file_of(cd['BackURL']), 'cols': cd['NumWidth'], 'rows': cd['NumHeight'], 'uniqueBack': cd['UniqueBack']}
            cards.append({'name': o.get('Nickname'), 'desc': o.get('Description'), 'gm': o.get('GMNotes'), 'tags': tg,
                          'cardId': o['CardID'], 'index': o['CardID'] % 100, 'deckKey': key})
        elif o.get('Name') in ('Custom_Tile', 'Custom_Token') and (m4 or 'Timepiece' in tg or 'Child' in tg):
            ci = o.get('CustomImage') or {}
            tiles.append({'kind': o['Name'], 'name': o.get('Nickname'), 'desc': o.get('Description'), 'gm': o.get('GMNotes'), 'tags': tg,
                          'front': file_of(ci.get('ImageURL')), 'back': file_of(ci.get('ImageSecondaryURL'))})
    for o in objs:   # the Module 4 reference card is a plain Card with its own deck sheet
        if o.get('Name') in ('Card', 'CardCustom') and 'M4Reference' in str(o.get('Nickname', '')) + str(tags(o)):
            (_, cd), = o['CustomDeck'].items()
            key = file_of(cd['FaceURL'])
            decks[key] = {'face': key, 'back': file_of(cd['BackURL']), 'cols': cd['NumWidth'], 'rows': cd['NumHeight'], 'uniqueBack': cd['UniqueBack']}
    manifest = {'decks': decks, 'cards': cards, 'tiles': tiles}
    json.dump(manifest, open(MANIFEST, 'w', encoding='utf-8'), indent=1)
    files = set(d['face'] for d in decks.values()) | set(d['back'] for d in decks.values() if d['back'])
    for t in tiles:
        files |= {x for x in (t['front'], t['back']) if x}
    open(os.path.join(CACHE, 'urls.txt'), 'w').write('\n'.join(sorted('https://steamusercontent-a.akamaihd.net/ugc/%s/%s/' % tuple(f.split('_')) for f in files)) + '\n')
    print('manifest: %d cards, %d decks, %d tiles; %d image files' % (len(cards), len(decks), len(tiles), len(files)))


def download():
    m = json.load(open(MANIFEST, encoding='utf-8'))
    files = set(d['face'] for d in m['decks'].values()) | set(d['back'] for d in m['decks'].values() if d['back'])
    for t in m['tiles']:
        files |= {x for x in (t['front'], t['back']) if x}
    os.makedirs(IMG, exist_ok=True)
    for f in sorted(files):
        path = os.path.join(IMG, f)
        if os.path.exists(path):
            continue
        uid, h = f.split('_')
        print('downloading', f)
        urllib.request.urlretrieve(HOST % (uid, h), path)


def cell(sheet, cols, rows, idx):
    w, h = sheet.size
    cw, ch = w // cols, h // rows
    r, c = divmod(idx, cols)
    return sheet.crop((c * cw, r * ch, (c + 1) * cw, (r + 1) * ch))


def cut():
    m = json.load(open(MANIFEST, encoding='utf-8'))
    src = open(CARDS_JS, encoding='utf-8').read()
    data = json.loads(src[src.index('= {') + 2: src.rindex(';')])
    os.makedirs(CARDS_OUT, exist_ok=True)
    os.makedirs(GFX_OUT, exist_ok=True)
    n = 0
    for deck in data['decks'].values():
        for card in deck:
            for side, spec in (card.get('tts') or {}).items():   # {"f": {"deck": <deckKey>, "index": 3, "back": false}, ...}
                d = m['decks'][spec['deck']]
                sheet = Image.open(os.path.join(IMG, d['back'] if spec.get('back') else d['face'])).convert('RGB')
                cell(sheet, d['cols'], d['rows'], spec['index']).save(os.path.join(CARDS_OUT, '%s-%s.jpg' % (card['id'], side)), quality=90)
                n += 1
    print('cut %d card images into %s' % (n, CARDS_OUT))
    t = 0
    for name, (front, back) in tile_names(m).items():
        for suffix, f in (('', front), ('-b', back)):
            if f and os.path.exists(os.path.join(IMG, f)):
                im = Image.open(os.path.join(IMG, f))
                if im.width > MAX_PLACARD_WIDTH:
                    im = im.resize((MAX_PLACARD_WIDTH, round(im.height * MAX_PLACARD_WIDTH / im.width)), Image.LANCZOS)
                im.save(os.path.join(GFX_OUT, 'm4-%s%s.png' % (name, suffix)))
                t += 1
    for key, d in m['decks'].items():   # the Module 4 reference card (a plain 1x1 card: one for each player)
        if d['cols'] == 1 and d['rows'] == 1:
            Image.open(os.path.join(IMG, d['face'])).convert('RGB').save(os.path.join(GFX_OUT, 'm4-reference.jpg'), quality=90)
            t += 1
        elif key.startswith('1829025658043947186'):   # the nine Isobank cards of Part 5 (3x3 sheet, one face each)
            sheet = Image.open(os.path.join(IMG, d['face'])).convert('RGB')
            for i in range(9):
                cell(sheet, d['cols'], d['rows'], i).save(os.path.join(GFX_OUT, 'm4-isobank-card-%d.jpg' % (i + 1)), quality=90)
                t += 1
    print('wrote %d tile images into %s' % (t, GFX_OUT))


# The six unnamed Custom_Tiles of the mod, in file order, are the augmentation chits of these cybernetics shapes (4C3).
AUGMENT_SHAPES = ['engine', 'lifesupport', 'jars', 'wardens', 'goo', 'batteries']
MAX_PLACARD_WIDTH = 2480   # the Module 4 placard is 9921x7016 in the mod: stored at A4 landscape 300 dpi

COLOURS = {'White': 'white', 'Red': 'red', 'Green': 'green', 'Purple': 'purple', 'Yellow': 'yellow', 'Black': 'grey'}


def tile_names(m):
    """Readable file names for the tiles: name -> (front file, back file). Player colours follow the game's own (TTS 'Black' = grey)."""
    out = {}
    unnamed = 0
    for t in m['tiles']:
        tg = t['tags'] or []
        col = next((COLOURS[x] for x in tg if x in COLOURS), None)
        n = t['name'] or ''
        if 'Timepiece' in tg:
            out['timepiece-%s' % col] = (t['front'], t['back'])
        elif 'Child' in tg:
            out['child-%s' % col] = (t['front'], t['back'])
        elif n == 'Default Chit':
            out['default-chit'] = (t['front'], t['back'])
        elif n == 'Exodus Market':
            out['exodus-market'] = (t['front'], None)
        elif n == 'Starship Token':
            out['starship'] = (t['front'], t['back'])
        elif n.startswith('Experience'):
            key = re.sub(r'[^a-z]+', '-', n.lower().replace('experience', '')).strip('-')
            out['medallion-%s' % key] = (t['front'], None)
        elif n == 'Isobank Starship Board':
            out['isobank-board'] = (t['front'], t['back'])
        elif not n and t['kind'] == 'Custom_Tile':
            out['augment-%s' % AUGMENT_SHAPES[unnamed]] = (t['front'], t['back'])   # the six augmentation chits of the Exodus Box
            unnamed += 1
    return out


def main(argv):
    if argv and argv[0] in ('-h', '--help'):
        print(__doc__)
        return
    if argv and argv[0] == '--decode':
        decode(argv[1] if len(argv) > 1 else MOD)
    elif argv and argv[0] == '--download':
        download()
    else:
        cut()


if __name__ == '__main__':
    main(sys.argv[1:])
