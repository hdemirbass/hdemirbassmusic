/*
 * Ported from Orchard (https://github.com/SFG5453/Orchard).
 *
 * Copyright (C) 2026 SFG545 (original Orchard implementation)
 * Copyright (C) 2026 hdemirbassmusic contributors (adapted from an open-source base)
 *
 * Orchard's original source is licensed under the GNU Affero General Public
 * License, version 3 or later. Per AGPLv3 section 13, this file is combined
 * here into the reference app -- a work licensed under the GNU General Public
 * License, version 3 or later -- and remains itself governed by the AGPLv3
 * as part of that combination.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero
 * General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

// JNI bridge to the vocal-separation front end.
//
// Unlike the mel front end this one is stereo and linear-frequency, because
// that is what open-unmix was trained on. The layout it produces is bin-major
// rather than frame-major specifically so it matches the model's tensor shape
// [1, 2, bins, frames] with no transpose on the Kotlin side.

#include <jni.h>

#include <vector>

#include "analyzer/vocal_spectrogram.h"
#include "jni_guard.h"

extern "C" {

// Takes the two channels as separate arrays rather than one interleaved one,
// mirroring the planar layout the front end wants and avoiding a deinterleave
// on either side of the boundary.
JNIEXPORT jfloatArray JNICALL
Java_com_hdemirbassmusic_music_playback_smart_VocalSpectrogram_nativeCompute(
    JNIEnv* env,
    jclass /* clazz */,
    jfloatArray left,
    jfloatArray right,
    jdouble sample_rate) {
  return hdemirbassmusic::smart::jni::RunGuarded(env, [&]() -> jfloatArray {
    std::vector<std::vector<float>> channels(2);
    if (!hdemirbassmusic::smart::jni::ReadFloatArray(env, left, "left must not be null", channels[0])) {
      return nullptr;
    }
    if (!hdemirbassmusic::smart::jni::ReadFloatArray(env, right, "right must not be null", channels[1])) {
      return nullptr;
    }

    const hdemirbassmusic::smart::VocalSpectrogram spectrogram =
        hdemirbassmusic::smart::ComputeVocalSpectrogram(channels, sample_rate);
    return hdemirbassmusic::smart::jni::ToJavaFloatArray(env, spectrogram.values);
  });
}

JNIEXPORT jint JNICALL
Java_com_hdemirbassmusic_music_playback_smart_VocalSpectrogram_nativeBins(
    JNIEnv* /* env */, jclass /* clazz */) {
  return static_cast<jint>(hdemirbassmusic::smart::kVocalSpectrogramBins);
}

JNIEXPORT jdouble JNICALL
Java_com_hdemirbassmusic_music_playback_smart_VocalSpectrogram_nativeSampleRate(
    JNIEnv* /* env */, jclass /* clazz */) {
  return hdemirbassmusic::smart::kVocalSpectrogramSampleRate;
}

JNIEXPORT jint JNICALL
Java_com_hdemirbassmusic_music_playback_smart_VocalSpectrogram_nativeHop(
    JNIEnv* /* env */, jclass /* clazz */) {
  return static_cast<jint>(hdemirbassmusic::smart::kVocalSpectrogramHop);
}

JNIEXPORT jint JNICALL
Java_com_hdemirbassmusic_music_playback_smart_VocalSpectrogram_nativeFftSize(
    JNIEnv* /* env */, jclass /* clazz */) {
  return static_cast<jint>(hdemirbassmusic::smart::kVocalSpectrogramFft);
}

}  // extern "C"
