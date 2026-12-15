# SONORA 1.2 baseline audit · 14 December 2026

The pre-change build and both local library backups passed the offline gate. The [subsequent live backup](baseline/device.md) also passed integrity checks. Phase 1 changes routing only. Any future schema work requires a fresh backup from the target installation.

## Reproducible source

The working checkout was on main at da3225310b987d10e1a17e262d7d5888ffc51000 with local work including untracked app files and the engineering roadmap. HEAD alone does not reproduce this build. The 152 non-vendor product inputs compared against the public worktree at 39ff77e44dde929360766b576302036e07ff53c2 matched, including local additions. Use the corresponding immutable v1.0 source commit eaa46734490d1fa7240700a0530c18588e99336e. Public packaging omits unused vendor samples. Existing working files, the public checkout and Git history were left in place. Build outputs, the SDK, local fixtures and logs stay outside version control.

## Build and playback

Gradle confirmed :app, :core-audio and :prototype. [Build evidence](baseline/build.md) records the APKs, tests and existing warnings. The [playback map](ARCHITECTURE.md) traces session, decoder, output and teardown. Key findings include an implicit upsampling fallback, unreliable requested-format reporting, possible stale route restoration, unbounded provider reads and mixer claims beyond the available evidence. See [limitations](KNOWN_LIMITATIONS.md).

## Data preserved

Both existing private snapshots had schema 5, matching Room identity 6cfc7afb2ef7c8cf2cfef5befe316915, clean integrity and foreign-key checks and no WAL sidecars. Each was copied outside the repository and verified by SHA-256. SQLite applied the two production 5→6 SQL statements and Room setup on separate in-memory copies. All exported v6 column sets matched, every preexisting entity row matched its original, cached_lyrics was empty and integrity and foreign-key checks passed again. This exercises SQLite migration SQL. Android Room validation requires instrumentation.

| Private snapshot | Tracks | Album rows | Folders | Embedded lyrics bytes | SHA-256 |
| --- | ---: | ---: | ---: | ---: | --- |
| sonora-library.db | 475 | 176 | 1 | 0 | b5e08be40f2f49c439ad9fbacb1eb096e97c72632ff566915be2cd76f1f66174 |
| library.db | 486 | 179 | 2 | 11914 | c158535f3d3520c6058e01562d8880d6f753ac989325f8e5b945249ad45468ce |

The historical 481-track / 189-album catalog cannot be confirmed from these snapshots. [Storage ownership and recovery](baseline/storage.md) and [device status](baseline/device.md) separate the archived checks from the pending Android run.
