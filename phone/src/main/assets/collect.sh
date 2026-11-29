# battery-info collector. Runs as the shell user (uid 2000) through Automate's
# "Shell command privileged" block; the flow writes this file before every run.
#
#   sh collect.sh [PACKAGE]
#
# With PACKAGE, first re-grants BATTERY_STATS and DUMP to it. Prints one line of JSON:
#   {"v":1,"uptime_s":…,"grant":{…},"battery":{…},"bt":[…]}
# Values are raw: sysfs numbers as the kernel prints them (µAh, µV, 0.1 °C, s since epoch),
# Bluetooth metadata as Android stores it (-1 = unknown). Serial numbers are never read.

PKG="$1"
PATH=/system/bin:/system/xbin:$PATH

esc() { sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | tr -d '\r\n'; }

# --- 1. re-grant -------------------------------------------------------------
grant=""
if [ -n "$PKG" ]; then
  for p in BATTERY_STATS DUMP; do
    out=$(pm grant "$PKG" "android.permission.$p" 2>&1); rc=$?
    [ -n "$grant" ] && grant="$grant,"
    grant="$grant\"$p\":{\"rc\":$rc,\"msg\":\"$(printf '%s' "$out" | head -c 200 | esc)\"}"
  done
fi

# --- 2. battery sysfs --------------------------------------------------------
node=""
for d in /sys/class/power_supply/*; do
  [ "$(cat "$d/type" 2>/dev/null)" = "Battery" ] && { node="$d"; break; }
done
bat=""
if [ -n "$node" ]; then
  bat="\"node\":\"${node##*/}\""
  for f in capacity status health charge_counter charge_full charge_full_design \
           charge_full_estimate cycle_count cycle_counts current_now current_avg \
           voltage_now voltage_ocv temp resistance resistance_avg health_status \
           health_index health_capacity_index health_impedance_index health_indi_cap \
           health_algo manufacturing_date first_usage_date time_to_full_now \
           time_to_empty_avg charge_type charging_policy charge_limit technology; do
    [ -r "$node/$f" ] || continue
    v=$(head -c 256 "$node/$f" 2>/dev/null | tr -d '\r\n')
    [ -z "$v" ] && continue
    case "$v" in
      *[!0-9-]*|-|*-*-*) bat="$bat,\"$f\":\"$(printf '%s' "$v" | esc)\"" ;;
      *) bat="$bat,\"$f\":$v" ;;
    esac
  done
fi

# --- 3. Bluetooth per-device metadata (per-bud and case levels) --------------
# BluetoothDevice.METADATA_*: 10/11/12 left/right/case battery, 13/14/15 their
# charging flags, 18 main battery, 19 main charging, 17 device type.
bt=$(dumpsys bluetooth_manager 2>/dev/null | awk '
  function js(s) { gsub(/\\/, "\\\\", s); gsub(/"/, "\\\"", s); return "\"" s "\"" }
  function num(s) { return (s ~ /^-?[0-9]+$/) ? s : js(s) }
  function bool(s) { return (s == "true") ? "true" : (s == "false") ? "false" : "null" }
  /^  Bonded devices:/ { inb = 1; next }
  inb && /^  [A-Z]/ { inb = 0 }
  inb && /^    [0-9A-Fa-fX:]+\(/ {
    a = substr($1, 1, 17); tail = tolower(substr(a, 13, 5))
    name = $0; sub(/^.*\] /, "", name)
    conn[tail] = ($0 ~ /ACL BR\/EDR:Y/ || $0 ~ /LE:Y\]/) ? "true" : "false"
    nm[tail] = name; order[++n] = tail; next
  }
  /^  Device: [0-9A-Fa-fX:]+ / { cur = tolower(substr($2, 13, 5)); inm = 0; next }
  cur != "" && /^    Custom Metadata:/ { inm = 1; next }
  cur != "" && /^  }/ { cur = ""; inm = 0; next }
  inm && /^      [0-9]+ / {
    k = $1 + 0; v = $0; sub(/^      [0-9]+ +/, "", v); sub(/ +$/, "", v)
    md[cur, k] = v
    if (k == 16 && match(v, /address=[0-9A-Fa-f%]+/)) {
      ad = substr(v, RSTART + 8, RLENGTH - 8); gsub(/%3A/, ":", ad); full[cur] = toupper(ad)
    }
  }
  END {
    out = ""
    for (i = 1; i <= n; i++) {
      t = order[i]
      if (!((t, 10) in md) && !((t, 12) in md) && !((t, 18) in md)) continue
      o = "{\"name\":" js(nm[t]) ",\"addr_tail\":" js(toupper(t))
      o = o ",\"addr\":" ((t in full) ? js(full[t]) : "null")
      o = o ",\"connected\":" conn[t]
      if ((t, 17) in md) o = o ",\"type\":" js(md[t, 17])
      if ((t, 18) in md) o = o ",\"main\":" num(md[t, 18])
      if ((t, 19) in md) o = o ",\"main_charging\":" bool(md[t, 19])
      if ((t, 10) in md) o = o ",\"left\":" num(md[t, 10])
      if ((t, 11) in md) o = o ",\"right\":" num(md[t, 11])
      if ((t, 12) in md) o = o ",\"case\":" num(md[t, 12])
      if ((t, 13) in md) o = o ",\"left_charging\":" bool(md[t, 13])
      if ((t, 14) in md) o = o ",\"right_charging\":" bool(md[t, 14])
      if ((t, 15) in md) o = o ",\"case_charging\":" bool(md[t, 15])
      out = out (out == "" ? "" : ",") o "}"
    }
    printf "%s", out
  }')

up=$(cut -d' ' -f1 /proc/uptime)
printf '{"v":1,"uptime_s":%s,"grant":{%s},"battery":{%s},"bt":[%s]}\n' "$up" "$grant" "$bat" "$bt"
