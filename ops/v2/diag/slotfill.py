#!/usr/bin/env python3
# slotfill.py [minutes [log]] -- slot-fill latency on a build host: when a running ticket ends and someone is waiting,
# how long until the next grant. Prints p50/p90 (seconds) over the last <minutes> (default 30).
# log defaults to /home/aether/work/bb-ticket-log.tsv (columns enqueued, granted, ended; "-" or empty = unset).
# A cancelled ticket (granted "-", ended set) stops waiting at its end: wait ends at granted, else ended, else still waiting.
import csv,datetime as d,time,sys,bisect
mins=int(sys.argv[1]) if len(sys.argv)>1 else 30
log=sys.argv[2] if len(sys.argv)>2 else "/home/aether/work/bb-ticket-log.tsv"
rows=list(csv.DictReader(open(log),delimiter="\t"))
P=lambda s:d.datetime.fromisoformat(s.replace("Z","+00:00")).timestamp() if s and s not in("-","") else None
now=time.time(); t0=now-mins*60
gr=sorted(P(r["granted"]) for r in rows if P(r.get("granted","")))
en=sorted(P(r["ended"]) for r in rows if P(r.get("ended","")) and P(r.get("granted","")))
enq=[(P(r["enqueued"]),P(r.get("granted","")) or P(r.get("ended","")) or 9e18) for r in rows if P(r.get("enqueued",""))]
fills=[]
for e in en:
  if e<t0: continue
  # only count when someone was waiting at e (enqueued<=e<granted)
  if not any(q<=e<g for q,g in enq): continue
  i=bisect.bisect_right(gr,e)
  if i<len(gr): fills.append(gr[i]-e)
fills.sort()
q=lambda p:fills[min(len(fills)-1,int(p*len(fills)))] if fills else None
print("window %dm fills=%d p50=%s p90=%s"%(mins,len(fills),q(.5),q(.9)))
