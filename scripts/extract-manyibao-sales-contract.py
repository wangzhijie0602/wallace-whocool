"""Export sanitized BI contracts directly from native flow.json and binary captures."""
import hashlib
import json
from pathlib import Path
import sys
from urllib.parse import urlsplit, parse_qsl, urlencode, quote

root, destination = map(Path, sys.argv[1:])
share = 'a491bc2e2ad0fc0a5002c70d2a68bed3'
page = 'd_ada15-64ehfiyz-3235bk'
resource = 'dc_ada15-2i3vswv7-28dg4k'
dashboard = '/dashboard/' + share
chart = f'/api/dashboardShare/{share}/dashboard/{page}/chart-data/{resource}'
context = dict(organId='90', ifWholeStore='false', jobTitle='storeManager', userName='fixture', userId='25')
safe = {'upgrade-insecure-requests', 'user-agent', 'accept', 'content-type', 'origin', 'sec-fetch-site',
        'sec-fetch-mode', 'sec-fetch-user', 'sec-fetch-dest', 'accept-encoding', 'accept-language', 'sugar-company', 'share-lang',
        'language', 'xweb_xhr', 'priority'}
found = {}
validated = 0
for file in sorted(root.rglob('flow.json')):
    flow = json.loads(file.read_text(encoding='utf-8-sig'))
    req, resp = flow.get('request', {}), flow.get('response') or {}
    url = urlsplit(req.get('url', ''))
    if url.hostname == 'mobile.whocool.cn' and url.path == '/report/module/load_modules' and resp.get('status_code') == 200:
        raw = (file.parent / req['body_file']).read_bytes()
        assert json.loads(raw) == {'language': 'zh'}
        headers = {key.lower(): value for key, value in req['headers']}
        found['modules'] = dict(sourceFlow=file.relative_to(root).as_posix(),
            sourceRequestSha256=hashlib.sha256(raw).hexdigest(), method=req['method'], path=url.path,
            httpVersion=req['http_version'], body=raw.decode('utf-8'),
            headers={key: value for key, value in headers.items() if key in safe or key == 'referer'})
        continue
    if url.hostname != 'hkbi2.whocool.cn' or url.path not in (dashboard, chart) or resp.get('status_code') != 200:
        continue
    headers = {key.lower(): value for key, value in req['headers']}
    raw = (file.parent / req['body_file']).read_bytes()
    response_raw = (file.parent / resp['body_file']).read_bytes()
    body = json.loads(raw) if url.path == chart else None
    if body is not None:
        conditions = {row['k']: row['v'] for row in body['conditions']}
        if conditions.get('select') != '3':
            continue
        assert headers['content-type'] == 'application/json;charset=UTF-8'
        assert json.loads(dict(parse_qsl(urlsplit(headers['referer']).query))['conditions']) == conditions
        response = json.loads(response_raw)
        assert response['status'] == 0
        assert {'item_num', 'item_name', 'item_count'}.issubset({column['id'] for column in response['data']['columns']})
        assert all(isinstance(row['item_num'], str) and isinstance(row['item_name'], str)
                   and isinstance(row['item_count'], (int, float)) for row in response['data']['rows'])
        validated += 1
    key = 'dashboard' if body is None else 'same-day' if conditions['date1'] == conditions['date2'] else 'range'
    if key in found:
        continue
    safe_headers = {key: value for key, value in headers.items() if key in safe}
    query = urlencode(context, quote_via=quote)
    output = dict(sourceFlow=file.relative_to(root).as_posix(),
                  sourceRequestSha256=hashlib.sha256(raw).hexdigest(),
                  sourceResponseSha256=hashlib.sha256(response_raw).hexdigest(),
                  method=req['method'], path=url.path, httpVersion=req['http_version'], headers=safe_headers)
    if body is None:
        output['query'] = query
    else:
        body['querys'] = context
        safe_headers['csrf-token'] = 'fresh-csrf'
        safe_headers['referer'] = 'https://hkbi2.whocool.cn' + dashboard + '?' + query + '&conditions=' + quote(json.dumps(conditions, ensure_ascii=False, separators=(',', ':')), safe='')
        output['body'] = json.dumps(body, ensure_ascii=False, separators=(',', ':'))
        output['startDate'], output['endDate'] = conditions['date1'], conditions['date2']
        output['originalResponseRowCount'] = len(response['data']['rows'])
        output['originalDataFields'] = list(response['data'])
        # Preserve the actual columns, row count and value types; replace all business values.
        sanitized = {'status': response['status'], 'data': {'columns': response['data']['columns'], 'rows': [
            {'item_num': f'{index:03}', 'item_name': f'fixture-{index}', 'item_count': index}
            for index, row in enumerate(response['data']['rows'], 1)]}}
        output['response'] = sanitized
    found[key] = output
if not {'dashboard', 'range', 'same-day'}.issubset(found):
    raise SystemExit('Missing native sales contracts')
destination.parent.mkdir(parents=True, exist_ok=True)
destination.write_text(json.dumps(dict(source='Native flow.json + request.bin + response.bin; no Python client executed',
    sourceCaptureDirectory=root.name, validatedSalesResponses=validated, requests=found), ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(f'Validated {validated} original sales responses; exported {len(found)} sanitized contracts. No credentials or cookies exported.')
