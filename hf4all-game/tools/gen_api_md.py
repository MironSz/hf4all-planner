"""Regenerate the command / query reference of API.md from server/src/main/resources/rpc-docs.tsv (the same file GET /api/rpc serves).

    python tools/gen_api_md.py

The test ApiDocsTest fails when a command or query registered in api/Rpc.java is missing from the TSV or from API.md.
"""
import os

HERE = os.path.dirname(os.path.abspath(__file__))
GAME = os.path.dirname(HERE)
TSV = os.path.join(GAME, 'server', 'src', 'main', 'resources', 'rpc-docs.tsv')
MD = os.path.join(GAME, 'API.md')

GROUPS = [
    ('actions.', 'Free actions and cargo (G)'), ('ops.', 'Operations (I) and their queries'), ('qs.', 'Quick Start (Appendix V1)'),
    ('movement.', 'Movement (H)'), ('events.', 'Turn, events and scoring'), ('politics.', 'Module 0 - Politics'),
    ('contracts.', 'Module 4 - contracts'), ('colonists.', 'Module 4 - Colonists'), ('futures.', 'Futures'),
    ('isobank.', 'Module 4 - isobank'), ('starship.', 'Module 4 - starship'), ('negotiation.', 'Deals between players (N)'), ('state.', 'State queries'),
]


def esc(s):
    return s.replace('|', '\\|')


def main():
    rows = []
    for line in open(TSV, encoding='utf-8').read().split('\n')[1:]:
        if line.strip():
            n, a, d = line.split('\t', 2)
            rows.append((n, a, d))
    out = ['<!-- RPC:BEGIN (generated from server/src/main/resources/rpc-docs.tsv by tools/gen_api_md.py - do not edit by hand) -->', '']
    for prefix, title in GROUPS:
        sel = [r for r in rows if r[0].startswith(prefix)]
        if not sel:
            continue
        out.append('### ' + title)
        out.append('')
        out.append('| Name | Arguments | What it does and when it is allowed |')
        out.append('|---|---|---|')
        for n, a, d in sel:
            out.append('| `%s` | `%s` | %s |' % (n, esc(a), esc(d)))
        out.append('')
    seen = {r[0] for g in GROUPS for r in rows if r[0].startswith(g[0])}
    rest = [r for r in rows if r[0] not in seen]
    if rest:
        out.append('### Other')
        out.append('')
        out.append('| Name | Arguments | What it does and when it is allowed |')
        out.append('|---|---|---|')
        for n, a, d in rest:
            out.append('| `%s` | `%s` | %s |' % (n, esc(a), esc(d)))
        out.append('')
    out.append('<!-- RPC:END -->')
    md = open(MD, encoding='utf-8').read()
    i = md.index('<!-- RPC:BEGIN')
    j = md.index('<!-- RPC:END -->') + len('<!-- RPC:END -->')
    open(MD, 'w', encoding='utf-8').write(md[:i] + '\n'.join(out) + md[j:])
    print('wrote %d entries' % len(rows))


main()
