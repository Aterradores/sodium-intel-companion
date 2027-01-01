"""Python 3.10+. Run python summarize.py <capture.csv> to produce a JSON summary."""
import csv, json, struct, sys
from collections import defaultdict
from statistics import mean
from pathlib import Path

def stats(v):
    v=sorted(v)
    def percentile(q):
        k=(len(v)-1)*q
        i=int(k)
        return round(v[i]+(k-i)*(v[min(i+1,len(v)-1)]-v[i]),6)
    return dict(n=len(v),mean=mean(v),p50=percentile(.5),p95=percentile(.95),
                p99=percentile(.99),p999=percentile(.999) if len(v)>=1000 else None,maximum=max(v))

def summarize(path):
    times=defaultdict(list)
    frames={}
    waits=defaultdict(list)
    submits={}
    commands=defaultdict(list)
    metadata={}
    with path.open(encoding='utf8') as source:
        reader=csv.reader(source)
        assert next(reader)==['event','frame','submission','host_ns','cpu_elapsed_ns','gpu_ns','x','y']
        for label,*fields in reader:
            f,i,at,cpu,gpu,x,y=map(int,fields)
            if label in ('clock','device','queue','counters','late'):
                metadata[label]=[cpu,gpu,x,y]
                continue
            if label=='frame':frames[f]=(cpu,x)
            if label=='submit':submits[i]=at+cpu
            if label=='commands' and gpu>=0:commands[i].append(gpu/1e6)
            if label in ('wait','timeout'):waits[f].append((cpu,i,at,x,y))
            if cpu>=0 and label!='staging':
                times[label+'_host'].append(cpu/1e6)
            if gpu>=0:times[label+'_gpu'].append(gpu/1e6)
    if 'clock' in metadata:
        metadata['tick_ns']=struct.unpack('f',struct.pack('i',metadata['clock'][3]))[0]
    spikes=[]
    for f,(dt,threshold) in frames.items():
        if not threshold:continue
        ns,target,at,prior,after=max(waits[f],default=(0,None,0,None,None))
        spikes.append(dict(frame=f,ms=dt/1e6,threshold_ms=threshold,target=target,
                           longest_wait_ms=ns/1e6,known_before=prior,known_after=after,
                           age_ms=(at-submits[target])/1e6 if target in submits else None,
                           gpu_ranges_ms=commands.get(target,[]),
                           classification='observed CPU wait dominates, root unknown' if ns>dt/2 else 'unknown'))
    return dict(note='Whole retained capture, including startup and cooldown. GPU intervals can overlap. No CPU/GPU clock subtraction.',
                metadata=metadata,intervals_ms={k:stats(v) for k,v in times.items()},spikes=spikes)

if __name__=='__main__':
    for name in sys.argv[1:]:
        path=Path(name)
        with path.with_suffix('.summary.json').open('x',encoding='utf8') as output:
            json.dump(summarize(path),output,indent=2)
