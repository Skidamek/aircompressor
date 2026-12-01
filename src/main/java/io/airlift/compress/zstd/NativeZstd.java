/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.airlift.compress.zstd;

import java.nio.ByteBuffer;

/**
 * Java 17 base stub for optional native {@code libzstd} acceleration.
 * On Java 22+, the Multi-Release JAR loads {@code META-INF/versions/22/.../NativeZstd}
 * which uses the Foreign Function &amp; Memory API to bind the system {@code libzstd} if present.
 */
final class NativeZstd
{
    private NativeZstd() {}

    static boolean isAvailable()
    {
        return false;
    }

    static int compress(byte[] input, int inputOffset, int inputLength, byte[] output, int outputOffset, int maxOutputLength, int level)
    {
        return -1;
    }

    static int compress(ByteBuffer inputBuffer, ByteBuffer outputBuffer, int level)
    {
        return -1;
    }

    static int decompress(byte[] input, int inputOffset, int inputLength, byte[] output, int outputOffset, int maxOutputLength)
    {
        return -1;
    }

    static int decompress(ByteBuffer inputBuffer, ByteBuffer outputBuffer)
    {
        return -1;
    }
}
