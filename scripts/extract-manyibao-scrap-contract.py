"""Read native captures only; export three allowlisted, sanitized scrap request contracts."""
import hashlib
import json
from pathlib import Path
import sys
from urllib.parse import urlsplit

root, destination = map(Path, sys.argv[1:])
prefix = '/pss/applets/business/inventory/store/scrap/'
paths = [prefix + name for name in ('get_list', 'get_one', 'get_scrap_material')]
safe_headers = {'language', 'user-agent', 'xweb_xhr', 'content-type', 'accept', 'sec-fetch-site',
                'sec-fetch-mode', 'sec-fetch-dest', 'referer', 'accept-encoding', 'accept-language', 'priority'}
found = {}
for session in sorted(root.glob('2026*'), reverse=True):
    for file in sorted(session.rglob('flow.json')):
        flow = json.loads(file.read_text(encoding='utf-8-sig'))
        req, resp = flow.get('request', {}), flow.get('response') or {}
        url = urlsplit(req.get('url', ''))
        if url.hostname != 'mobile.whocool.cn' or url.path not in paths or url.path in found or resp.get('status_code') != 200:
            continue
        raw = (file.parent / req['body_file']).read_bytes()
        body = json.loads(raw)
        if url.path == paths[0] and body != {'page': {'pageSize': 10, 'currentPage': 1}, 'auditStatusName': '单据状态', 'scrapType': 1}:
            continue
        if url.path == paths[1]:
            body = {key: '1001' if key == 'id' else value for key, value in body.items()}
            if body != {'id': '1001'}:
                raise SystemExit('Unexpected detail body')
        if url.path == paths[2] and body != {}:
            raise SystemExit('Unexpected catalog body')
        headers = {key.lower(): value for key, value in req['headers'] if key.lower() in safe_headers}
        for name in ('x-token', 'x-token-mini'):
            headers[name] = 'synthetic-token'
        found[url.path] = {'sourceFlow': file.relative_to(root).as_posix(),
                           'sourceRequestSha256': hashlib.sha256(raw).hexdigest(),
                           'method': req['method'], 'path': url.path,
                           'body': json.dumps(body, ensure_ascii=False, separators=(',', ':')), 'headers': headers}
    if len(found) == len(paths):
        break
if set(found) != set(paths):
    raise SystemExit('Missing native scrap request captures')
destination.parent.mkdir(parents=True, exist_ok=True)
destination.write_text(json.dumps({'source': 'Original mini-program captures; no Python client executed',
                                   'requests': [found[path] for path in paths]}, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print('Extracted 3 sanitized native scrap contracts; no network used.')
