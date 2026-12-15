# Native PCM data contract

One source frame contains one sample per channel. FLAC block sizes, seek positions, decoded counts and playback position use source frames. The ring counts individual samples. Packed output buffers count bytes.

## Decode and representation

[DecoderCore](../core-audio/src/main/cpp/decoder_core.h) reads a 34-byte STREAMINFO block first, then finishes metadata before starting the decoder worker. It accepts mono or stereo, a nonzero rate within libFLAC's range, 4 through 32 valid bits and ordered block bounds of 16 through 65,535 frames. A zero total means the duration is unknown. The control thread learns the final count at clean EOF. Seeking requires a known count and a seekable input.

Every audio block must match the source rate, channels, precision and expected starting frame. A block must fit the declared maximum and any known remaining length. The last block can be short. libFLAC can also trim the first block returned by an absolute seek. An empty stream, inconsistent count, decoder error or failed read gates output and reports failure. Clean EOF allows the remaining PCM and output queue to drain.

libFLAC supplies signed, sign-extended integers in separate channel arrays. A sample with B valid bits becomes a signed 32-bit integer with value x × 2^(32 − B). The implementation shifts the unsigned bit pattern to preserve negative values. Mono stays mono. Stereo becomes left, right, left, right. The ring stores native integers. Integer packing writes the most significant bytes in little-endian order. For example, 24-bit −1 becomes 0xffffff00 in the ring and ff ff ff in packed 24-bit output. A narrower destination discards low bits. Gain, resampling and floating-point conversion require separate evaluation.

## Ring ownership and lifecycle

[PcmRing](../core-audio/src/main/cpp/core_primitives.h) reserves 262,144 samples (1 MiB). The working limit is the larger of 16,384 samples, half a second of source PCM and one maximum FLAC block, capped by the allocation. The block allowance lets libFLAC publish the result of a seek synchronously while the consumer is gated.

One producer publishes completed samples with a release store. One consumer acquires that index and releases its read index after copying. The producer acquires the read index before reuse. Unsigned 32-bit index subtraction survives wrap. Zero distance means empty and the working limit means full. The decoder publishes whole frames, waits for space on its own thread and checks cancellation during the wait. Reads return only available whole frames. AAudio fills the rest with silence. The direct feeder can retry a short read.

Control gates reads, waits for active readers to leave, invalidates the producer generation and joins the worker before resetting indices or replacing the source. A delayed provider read holds its own descriptor and buffer. During seek the control thread takes exclusive producer ownership until the worker restarts. A queued track with the same format can continue in the same ring. The visible track changes once both consumption and the output head reach the boundary.

## Counters and evidence

| Signal | Meaning |
| --- | --- |
| Decoded | Source frames published into the ring, including the seek base. |
| Submitted | Source frames pulled from the ring, including the seek base. |
| Position | Output head converted to source frames and bounded by submission and known duration. A new baseline starts after a flush. Late backward readings are ignored across normal 32-bit wrap. |
| Starvation | Short ring reads before EOF while playback is enabled. A single callback can issue multiple reads. |
| Underrun or xrun | Platform reports from AudioTrack or AAudio where available. An unavailable counter supplies no evidence of zero events. |
| Provider timeout | A reader exceeded a bounded I/O or cancellation wait. Decoder scheduling stalls have no separate count. |

[Runtime tests](../core-audio/src/main/cpp/core_runtime_tests.cpp) compute the expected interleaved PCM before encoding the fixtures. They compare decoded mono and stereo samples at 16, 20, 24 and 32 bits, including extrema, zero, alternating channels, partial final blocks and seeks with and without a table. [Primitive tests](../core-audio/src/main/cpp/native_tests.cpp) exercise integer packing, index wrap, concurrent transfer and playback head updates. These comparisons cover the application stages exercised by the tests. See [playback integrity](AUDIO_INTEGRITY.md) for output evidence and its limits.
