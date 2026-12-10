#!/usr/bin/env bash
set -uo pipefail
# Lightweight reachability check for the 9 lyric provider endpoints.
# Uses a known test query ("Blinding Lights" / "The Weeknd").

check() {
  local name="$1"
  local url="$2"
  local code
  code=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 10 \
    -A "MiniLyricsAndroid/1.0" "$url" || echo "000")
  if [[ "$code" =~ ^2[0-9]{2}$ ]]; then
    printf "[OK]   %-12s HTTP %s\n" "$name" "$code"
  else
    printf "[WARN] %-12s HTTP %s (%s)\n" "$name" "$code" "$url"
    return 1
  fi
}

failures=0
check "iTunes"     "https://itunes.apple.com/search?term=Blinding+Lights+The+Weeknd&media=music&entity=song&limit=1" || ((failures++))
check "Apple"      "https://lyrics.paxsenix.org/apple-music/lyrics?id=1488408568" || ((failures++))
check "LyricsPlus" "https://lyricsplus.prjktla.my.id/v2/lyrics/get?title=Blinding%20Lights&artist=The%20Weeknd" || ((failures++))
check "LrcRed"     "https://lrc.red/search.json?q=Blinding%20Lights" || ((failures++))
check "bLyrics"    "https://lyrics-api.boidu.dev/getLyrics?s=Blinding%20Lights&a=The%20Weeknd" || ((failures++))
check "Unison"     "https://unison.boidu.dev/lyrics?song=Blinding%20Lights&artist=The%20Weeknd" || ((failures++))
check "AMLL"       "https://api.amll.dev/v1/lyrics/search?musicName=Blinding%20Lights" || ((failures++))
check "LRCLIB"     "https://lrclib.net/api/get?track_name=Blinding%20Lights&artist_name=The%20Weeknd" || ((failures++))
check "NetEase"    "https://music.163.com/api/song/lyric?id=1407551413&lv=1&kv=1&tv=-1" || ((failures++))
check "RMM"        "https://lyrics.rmmreviv.al/lyrics?id=1488408568" || ((failures++))

echo "Done. Failures: $failures"
exit 0
