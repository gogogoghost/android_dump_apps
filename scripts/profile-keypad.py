#!/usr/bin/env python3
"""Read Android memory counters or run a repeatable OrangeOS app/home workload."""
import argparse
import json
import re
import statistics
import subprocess
import time


# Repeated phone and message entries distinguish useful reuse from a long sweep.
ROUTE = ('phone', 'contacts', 'messages', 'phone', 'messages', 'clock',
         'calculator', 'calendar', 'files', 'settings', 'contacts', 'phone', 'messages')


def shell(command):
    return subprocess.check_output(['adb', 'shell', command], text=True, timeout=45).strip()


def snapshot():
    settings = shell('dumpsys activity settings')
    limits = {k: int(v) for k, v in re.findall(r'CUR_MAX_(CACHED|EMPTY)_PROCESSES=(\d+)', settings)}
    if 'CACHED' not in limits:
        raise SystemExit('Could not read effective ActivityManager limits')
    cached = shell('dumpsys activity oom | grep -c "cached=true" || true')
    mem = dict(re.findall(r'^(\w+):\s+(\d+)', shell('cat /proc/meminfo'), re.M))
    vm = dict(re.findall(r'^(\w+) (\d+)', shell('cat /proc/vmstat'), re.M))
    snapshots = shell('dumpsys window | grep -c "snapshot=TaskSnapshot" || true')

    def optional(path, field):
        values = shell('cat ' + path + ' 2>/dev/null || true').split()
        return int(values[field]) if len(values) > field else None

    return dict(snapshots=int(snapshots), limit=limits['CACHED'], empty_limit=limits.get('EMPTY'), cached=int(cached),
                available_kib=int(mem['MemAvailable']), total_kib=int(mem['MemTotal']),
                swap_used_kib=int(mem['SwapTotal']) - int(mem['SwapFree']),
                zram_bytes=optional('/sys/block/zram0/mm_stat', 2),
                zram_failed_writes=optional('/sys/block/zram0/io_stat', 1),
                swapin_pages=int(vm['pswpin']), swapout_pages=int(vm['pswpout']),
                stalls=sum(int(v) for k, v in vm.items() if k.startswith('allocstall')))


def launch(app):
    intent = ('HOME -n cc.jaxy.oos.launcher/.MainActivity' if app == 'launcher' else
              'LAUNCHER -f 0x10200000 -n cc.jaxy.oos.' + app + '/.MainActivity')
    out = shell('am start -W -a android.intent.action.MAIN -c android.intent.category.' + intent)
    fields = dict(re.findall(r'^(\w+): (.+)$', out, re.M))
    expected = 'cc.jaxy.oos.' + app + '/'
    # Oreo may omit Activity for an existing task brought to the front.
    component = fields.get('Activity')
    correct = (component.startswith(expected) if component else
               expected in shell('dumpsys activity activities | grep -m1 mResumedActivity || true'))
    if fields.get('Status') != 'ok' or 'WaitTime' not in fields or not correct:
        raise SystemExit('Unexpected foreground component or launch failure for ' + app)
    time.sleep(0.45)
    return dict(app=app, wait_ms=int(fields['WaitTime']), state=fields.get('LaunchState'))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--expect-cache', type=int, help='require this effective process limit')
    parser.add_argument('--rounds', type=int, default=0, help='open apps and HOME this many times (default read-only)')
    args = parser.parse_args()
    if args.rounds < 0:
        parser.error('rounds must be nonnegative')
    if shell('getprop sys.boot_completed') != '1':
        raise SystemExit('Android has not completed boot')
    boot = shell('cat /proc/sys/kernel/random/boot_id')
    before = snapshot()
    print(json.dumps(dict(before=before)), flush=True)
    if args.expect_cache is not None and args.expect_cache != before['limit']:
        raise SystemExit('Unexpected cache limit')
    for n in range(args.rounds):
        if 'mWakefulness=Awake' not in shell('dumpsys power | grep mWakefulness='):
            raise SystemExit('Open the phone and wake the display before starting')
        results = []
        for app in ROUTE:
            results.append(launch(app))
            results.append(launch('launcher'))
        time.sleep(2)
        if 'mWakefulness=Awake' not in shell('dumpsys power | grep mWakefulness='):
            raise SystemExit('Display slept during the workload. Wake it and rerun this round')
        after = snapshot()
        if shell('cat /proc/sys/kernel/random/boot_id') != boot or after['limit'] != before['limit']:
            raise SystemExit('Boot or process limit changed during measurement')
        if before['empty_limit'] != after['empty_limit']:
            raise SystemExit('Empty process limit changed during measurement')
        delta = {k: after[k] - before[k] for k in ('swapin_pages', 'swapout_pages', 'stalls', 'zram_failed_writes')
                 if after[k] is not None and before[k] is not None}
        print(json.dumps(dict(round=n + 1, after=after, delta=delta,
                              cold_starts=sum(x['state'] == 'COLD' for x in results)
                              if any(x['state'] for x in results) else None,
                              home_median_ms=statistics.median(x['wait_ms'] for x in results[1::2]),
                              app_median_ms=statistics.median(x['wait_ms'] for x in results[::2]),
                              launches=results)), flush=True)
        before = after


if __name__ == '__main__':
    main()
