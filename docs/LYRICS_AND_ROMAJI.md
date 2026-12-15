# Lyrics and Japanese readings

OfflineLyrics loads cached_lyrics by track and provider on the IO dispatcher. Changed local lyrics invalidate their cache entry. Explicit provider fetches can populate the cache. Timed lines retain word marks. Plain text uses an untimed fallback. JapaneseRomajiConverter runs on the Default dispatcher and stores indexed readings in ipadic-v2 JSON. The combined payload must stay below 1,800,000 bytes. Oversized readings can be regenerated. Schema 7 adds ReadingOverride.

Device tests covered concurrent cached providers, Japanese readings, offline word timing and lyric scrolling. Live provider availability remains unverified.
