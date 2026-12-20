import sys, os, json, time, glob, re
sys.path.insert(0, os.path.dirname(__file__))
from one import check
E = '/Users/yiasirahmed/Projects/manzil-recite/samples/eval'
out = {'correct': [], 'neg': []}
for d in sorted(glob.glob(E + '/*_*kbps')):
    rec = os.path.basename(d).split('_')[0]
    for f in sorted(glob.glob(d + '/*.mp3')):
        n = os.path.basename(f)[:6]; s, a = int(n[:3]), int(n[3:])
        try:
            dur, dt, res = check(f, s, a)
        except Exception as e:
            out['correct'].append({'rec': rec, 'aya': f'{s}:{a}', 'err': str(e)[:100]}); continue
        bad = [{'w': w['word'], 'notes': [{k: v for k, v in nn.items() if k != 'msg'} | {'msg': nn.get('msg', {}).get('en')} for nn in w['notes']]} for w in res if not w['ok']]
        out['correct'].append({'rec': rec, 'aya': f'{s}:{a}', 'dur': round(dur, 1), 't': round(dt, 2), 'words': len(res), 'bad': bad})
for f in sorted(glob.glob(E + '/neg/*_cut*.wav') + glob.glob(E + '/neg/*_swap*.wav')):
    m = re.match(r'(\w+?)_(\d{3})(\d{3})_(cut|swap)(\d+)', os.path.basename(f))
    rec, s, a, kind, wi = m.group(1), int(m.group(2)), int(m.group(3)), m.group(4), int(m.group(5))
    try:
        dur, dt, res = check(f, s, a)
    except Exception as e:
        out['neg'].append({'f': os.path.basename(f), 'err': str(e)[:100]}); continue
    flagged = [i for i, w in enumerate(res) if not w['ok']]
    out['neg'].append({'f': os.path.basename(f), 'kind': kind, 'word': wi, 'dur': round(dur, 1), 'flagged': flagged, 'caught': any(abs(i - wi) <= 1 for i in flagged)})
json.dump(out, open(os.path.join(os.path.dirname(__file__), 'results.json'), 'w'), ensure_ascii=False, indent=1)
print('done')
