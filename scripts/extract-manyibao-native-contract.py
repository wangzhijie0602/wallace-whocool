"""Extract sanitized native mini-program request contracts from mitmproxy out/ captures.

Usage: python scripts/extract-manyibao-native-contract.py CAPTURE_ROOT OUTPUT_JSON
Reads flow.json/request.bin/response.bin only; no client code runs and no network is used.
"""
import hashlib
import hmac
import json
from pathlib import Path
import sys
from urllib.parse import urlsplit, parse_qsl

root, destination = map(Path, sys.argv[1:])
paths = ['/upcp/user/applets/login', '/upcp/user/info',
         '/pss/applets/business/inventory/store/inventory/get_list',
         '/pss/applets/business/inventory/store/inventory/get_one',
         '/pss/applets/business/deliver/get_list']
selected = {}
for session in sorted(root.iterdir(), reverse=True):
    if not session.is_dir() or not session.name[:8].isdigit():
        continue
    for file in sorted(session.rglob('flow.json'), reverse=True):
        flow = json.loads(file.read_text(encoding='utf-8-sig'))
        req, resp = flow.get('request', {}), flow.get('response') or {}
        url = urlsplit(req.get('url', ''))
        if url.hostname != 'mobile.whocool.cn' or url.path not in paths or url.path in selected or resp.get('status_code') != 200:
            continue
        raw = (file.parent / req['body_file']).read_bytes()
        body = json.loads(raw) if raw else None
        if url.path.endswith('inventory/get_list') and (not body or body.get('stockType') != 'month_inventory'):
            continue
        selected[url.path] = (file, flow, raw, body)
    if len(selected) == len(paths):
        break
if set(selected) != set(paths):
    raise SystemExit('Missing native captures: ' + str(set(paths) - set(selected)))
key = '448be236ea948521ea0c0cfbcd99764c'
epoch = 1800000000
code = '0aZ0' * 8
def signature(timestamp):
    return hmac.new(key.encode(), (key + 'methoduu' + 'reqtime' + str(timestamp)).encode(), hashlib.sha1).hexdigest()
requests = []
for path in paths:
    file, flow, raw, body = selected[path]
    req, resp = flow['request'], flow['response']
    query = dict(parse_qsl(urlsplit(req['url']).query))
    if query.get('method') != 'uu' or query.get('sign') != signature(query['reqtime']):
        raise SystemExit('Capture signature does not match the verified protocol: ' + path)
    headers = dict(req['headers'])
    headers = {name.lower(): value for name, value in headers.items()}
    for name in ('x-token', 'x-token-mini'):
        if name in headers:
            headers[name] = 'synthetic-token'
    if any(name in headers for name in ('cookie', 'authorization')):
        raise SystemExit('Unexpected sensitive header; explicit redaction required')
    if path == paths[0]:
        body = {name: {'passWord': 'TestPwd!', 'userName': 'fixture', 'code': code}[name] for name in body}
    if path == paths[3]:
        body['id'] = '9000001' if isinstance(body['id'], str) else 9000001
    serialized = json.dumps(body, ensure_ascii=False, separators=(',', ':')) if body is not None else ''
    if 'content-length' in headers:
        headers['content-length'] = str(len(serialized.encode('utf-8')))
    requests.append({'sourceFlow': str(file.relative_to(root)).replace('\\', '/'),
                     'sourceFlowSha256': hashlib.sha256(file.read_bytes()).hexdigest(),
                     'sourceRequestSha256': hashlib.sha256(raw).hexdigest(),
                     'sourceResponseSha256': hashlib.sha256((file.parent / resp['body_file']).read_bytes()).hexdigest(),
                     'method': req['method'], 'path': path, 'version': req['http_version'],
                     'query': f'method=uu&reqtime={epoch}&sign={signature(epoch)}',
                     'headers': headers, 'body': serialized,
                     'responseEncoding': dict(resp['headers']).get('content-encoding', '')})
result = {'source': 'Original Manyibao mini-program flow.json and binary request/response captures; not the HLS Python client',
          'dynamicFields': ['userName', 'passWord', 'code', 'id', 'x-token', 'x-token-mini', 'reqtime', 'sign'],
          'fixedTime': epoch, 'fixedCode': code, 'username': 'fixture', 'password': 'TestPwd!',
          'passportKey': key, 'requests': requests}
destination.parent.mkdir(parents=True, exist_ok=True)
destination.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print('Extracted 5 native request contracts. Sensitive values replaced; no network used.')
