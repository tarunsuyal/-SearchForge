"""Check the seeded local or Docker demo, with no external packages."""
import json, sys, urllib.request, urllib.parse
base='http://127.0.0.1:'+ (sys.argv[1] if len(sys.argv)>1 else '8090') +'/api/'
def get(path):
    with urllib.request.urlopen(base+path,timeout=35) as response:
        return json.load(response)
print(get('stats'))
assert 'search' in get('suggest?q=sea')
path='search?q=distributed%20search&all=true'
first=get(path+'&fresh=true')
assert not first['partial'] and any(r['title']=='Distributed search and replication' for r in first['results'])
second=get(path)
assert first['results']==second['results'] and second['cache']=='LRU'
print('Seeded search, autocomplete and LRU passed',first['sources'])
