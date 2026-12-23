"""Run with Python 3 after starting SearchForge. Reports client-side timings."""
import argparse, concurrent.futures, json, math, statistics, time, urllib.request
from urllib.parse import urlencode

parser = argparse.ArgumentParser()
parser.add_argument('--port', type=int, default=8090)
parser.add_argument('--requests', type=int, default=100)
parser.add_argument('--workers', type=int, default=4)
args = parser.parse_args()
base = f'http://127.0.0.1:{args.port}/api/'
queries = ['distributed search', 'java', 'cache', 'document index', 'replica']
def fetch(path):
    with urllib.request.urlopen(base + path, timeout=35) as response:
        return json.load(response)
def run(i):
    start = time.perf_counter()
    answer = fetch('search?' + urlencode(dict(q=queries[i % len(queries)], fresh=str(fresh).lower())))
    if answer['partial']:
        raise RuntimeError('Incomplete cluster. Check Metrics before benchmarking.')
    return 1000 * (time.perf_counter() - start)
stats = fetch('stats')
print('Documents',stats['docs'],'Shards',stats['shards'],'Workers',args.workers)
for fresh in (True,False):
    for i in range(len(queries)):
        run(i)
    with concurrent.futures.ThreadPoolExecutor(args.workers) as pool:
        start = time.perf_counter()
        times = sorted(pool.map(run, range(args.requests)))
        elapsed = time.perf_counter() - start
    print('Bypass' if fresh else 'Cached', len(times),'requests',
          'p50 %.2f ms, p95 %.2f ms, %.2f req/s' %
          (statistics.median(times), times[math.ceil(.95*len(times))-1], len(times)/elapsed))
