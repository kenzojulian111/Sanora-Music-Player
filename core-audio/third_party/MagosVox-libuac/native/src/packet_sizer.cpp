// SPDX-License-Identifier: MPL-2.0
// Copyright (C) 2026 MagosVox
// This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy of the MPL was not distributed with this file, You can obtain one at https://mozilla.org/MPL/2.0/.
//
// Adapted from: MagosVox/libuac, native/src/packet_sizer.cpp
// Upstream URL: https://github.com/MagosVox/libuac
// Commit: 71d82fd14a1a93d28b0807c5744dfe901df9cf21
// License: MPL-2.0. SONORA also offers this file under GPL-3.0 as part of
// the combined work under MPL 2.0 section 3.3. See ../../UPSTREAM.md.
// Modifications for SONORA: attribution and license comments only.

#include "packet_sizer.h"

namespace libuac {

int PacketSizer::Next(bool feedback_trusted, double smoothed_hz) {
    const int numerator = remainder + sample_rate_hz;
    const int nominal_frames = numerator / packet_rate_hz;
    remainder = numerator % packet_rate_hz;

    int frames;
    if (feedback_trusted && smoothed_hz > 1.0) {
        accumulator += smoothed_hz;
        frames = static_cast<int>(accumulator / static_cast<double>(packet_rate_hz));
        accumulator -= frames * static_cast<double>(packet_rate_hz);
    } else {
        frames = nominal_frames;
    }

    if (frames == 0) frames = 1;

    int length = frames * bytes_per_frame;
    last_was_clamped = false;
    if (length > max_packet_bytes) {
        int max_frames = max_packet_bytes / bytes_per_frame;
        if (max_frames < 1) max_frames = 1;
        length = max_frames * bytes_per_frame;
        ++clamp_count;
        last_was_clamped = true;
    }

    last_packet_bytes = length;
    return length;
}

}  // namespace libuac
