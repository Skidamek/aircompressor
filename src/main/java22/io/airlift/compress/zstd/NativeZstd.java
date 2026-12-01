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

import io.airlift.compress.MalformedInputException;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * Java 22+ FFM binding to the system {@code libzstd} library.
 *
 * <p>Silently probes for a system {@code libzstd} at class init; if unavailable, restricted, or
 * disabled via {@code -Daircompressor.native.disable=true}, {@link #isAvailable()} returns
 * {@code false} without logging or throwing, and callers fall back to pure Java.
 */
final class NativeZstd
{
    private static final Cleaner CLEANER = Cleaner.create();

    private static final boolean AVAILABLE;
    private static final MethodHandle CREATE_CCTX;
    private static final MethodHandle FREE_CCTX;
    private static final MethodHandle COMPRESS_CCTX;
    private static final MethodHandle CREATE_DCTX;
    private static final MethodHandle FREE_DCTX;
    private static final MethodHandle DECOMPRESS_DCTX;
    private static final MethodHandle IS_ERROR;

    private static final ThreadLocal<ContextHandle> TL_CCTX = ThreadLocal.withInitial(() -> allocContext(true));
    private static final ThreadLocal<ContextHandle> TL_DCTX = ThreadLocal.withInitial(() -> allocContext(false));

    static {
        boolean available = false;
        MethodHandle createCCtx = null;
        MethodHandle freeCCtx = null;
        MethodHandle compressCCtx = null;
        MethodHandle createDCtx = null;
        MethodHandle freeDCtx = null;
        MethodHandle decompressDCtx = null;
        MethodHandle isError = null;

        if (!Boolean.getBoolean("aircompressor.native.disable")) {
            try {
                SymbolLookup lib = loadSystemZstd();
                if (lib != null) {
                    Linker linker = Linker.nativeLinker();
                    Linker.Option criticalHeap = Linker.Option.critical(true);

                    createCCtx = downcall(linker, lib, "ZSTD_createCCtx",
                            FunctionDescriptor.of(ValueLayout.ADDRESS));
                    freeCCtx = downcall(linker, lib, "ZSTD_freeCCtx",
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
                    compressCCtx = downcall(linker, lib, "ZSTD_compressCCtx",
                            FunctionDescriptor.of(
                                    ValueLayout.JAVA_LONG,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.JAVA_LONG,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.JAVA_LONG,
                                    ValueLayout.JAVA_INT),
                            criticalHeap);
                    createDCtx = downcall(linker, lib, "ZSTD_createDCtx",
                            FunctionDescriptor.of(ValueLayout.ADDRESS));
                    freeDCtx = downcall(linker, lib, "ZSTD_freeDCtx",
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
                    decompressDCtx = downcall(linker, lib, "ZSTD_decompressDCtx",
                            FunctionDescriptor.of(
                                    ValueLayout.JAVA_LONG,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.JAVA_LONG,
                                    ValueLayout.ADDRESS,
                                    ValueLayout.JAVA_LONG),
                            criticalHeap);
                    isError = downcall(linker, lib, "ZSTD_isError",
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                            criticalHeap);

                    if (createCCtx != null && freeCCtx != null && compressCCtx != null
                            && createDCtx != null && freeDCtx != null && decompressDCtx != null
                            && isError != null) {
                        // Smoke-test allocating and freeing one context so any restricted-access or ABI issue
                        // is caught silently here rather than during a real call.
                        MemorySegment testCtx = (MemorySegment) createDCtx.invokeExact();
                        if (!testCtx.equals(MemorySegment.NULL)) {
                            long ignored = (long) freeDCtx.invokeExact(testCtx);
                            available = true;
                        }
                    }
                }
            }
            catch (Throwable ignored) {
                available = false;
            }
        }

        AVAILABLE = available;
        CREATE_CCTX = available ? createCCtx : null;
        FREE_CCTX = available ? freeCCtx : null;
        COMPRESS_CCTX = available ? compressCCtx : null;
        CREATE_DCTX = available ? createDCtx : null;
        FREE_DCTX = available ? freeDCtx : null;
        DECOMPRESS_DCTX = available ? decompressDCtx : null;
        IS_ERROR = available ? isError : null;
    }

    private NativeZstd() {}

    static boolean isAvailable()
    {
        return AVAILABLE;
    }

    static int compress(byte[] input, int inputOffset, int inputLength, byte[] output, int outputOffset, int maxOutputLength, int level)
    {
        if (!AVAILABLE) {
            return -1;
        }
        MemorySegment src = MemorySegment.ofArray(input).asSlice(inputOffset, inputLength);
        MemorySegment dst = MemorySegment.ofArray(output).asSlice(outputOffset, maxOutputLength);
        return compressSegments(src, inputLength, dst, maxOutputLength, level);
    }

    static int compress(ByteBuffer inputBuffer, ByteBuffer outputBuffer, int level)
    {
        if (!AVAILABLE) {
            return -1;
        }
        int inLen = inputBuffer.remaining();
        int outCap = outputBuffer.remaining();
        MemorySegment src = sliceBuffer(inputBuffer, inLen);
        MemorySegment dst = sliceBuffer(outputBuffer, outCap);
        return compressSegments(src, inLen, dst, outCap, level);
    }

    static int decompress(byte[] input, int inputOffset, int inputLength, byte[] output, int outputOffset, int maxOutputLength)
    {
        if (!AVAILABLE) {
            return -1;
        }
        if (inputLength == 0) {
            return 0;
        }
        MemorySegment src = MemorySegment.ofArray(input).asSlice(inputOffset, inputLength);
        MemorySegment dst = MemorySegment.ofArray(output).asSlice(outputOffset, maxOutputLength);
        return decompressSegments(src, inputLength, dst, maxOutputLength);
    }

    static int decompress(ByteBuffer inputBuffer, ByteBuffer outputBuffer)
    {
        if (!AVAILABLE) {
            return -1;
        }
        int inLen = inputBuffer.remaining();
        if (inLen == 0) {
            return 0;
        }
        int outCap = outputBuffer.remaining();
        MemorySegment src = sliceBuffer(inputBuffer, inLen);
        MemorySegment dst = sliceBuffer(outputBuffer, outCap);
        return decompressSegments(src, inLen, dst, outCap);
    }

    private static int compressSegments(MemorySegment src, int srcLen, MemorySegment dst, int dstCap, int level)
    {
        ContextHandle ctx = TL_CCTX.get();
        if (ctx == null) {
            return -1;
        }
        try {
            long rc = (long) COMPRESS_CCTX.invokeExact(ctx.ptr, dst, (long) dstCap, src, (long) srcLen, level);
            if ((int) IS_ERROR.invokeExact(rc) != 0) {
                return -1;
            }
            if (rc > Integer.MAX_VALUE) {
                return -1;
            }
            return (int) rc;
        }
        catch (Throwable ignored) {
            return -1;
        }
    }

    private static int decompressSegments(MemorySegment src, int srcLen, MemorySegment dst, int dstCap)
    {
        ContextHandle ctx = TL_DCTX.get();
        if (ctx == null) {
            return -1;
        }
        try {
            long rc = (long) DECOMPRESS_DCTX.invokeExact(ctx.ptr, dst, (long) dstCap, src, (long) srcLen);
            if ((int) IS_ERROR.invokeExact(rc) != 0) {
                throw new MalformedInputException(0, "Native zstd decompression failed");
            }
            if (rc > Integer.MAX_VALUE) {
                throw new MalformedInputException(0, "Decompressed size exceeds Integer.MAX_VALUE");
            }
            return (int) rc;
        }
        catch (MalformedInputException e) {
            throw e;
        }
        catch (Throwable ignored) {
            return -1;
        }
    }

    private static MemorySegment sliceBuffer(ByteBuffer buf, int len)
    {
        if (buf.hasArray()) {
            return MemorySegment.ofArray(buf.array()).asSlice(buf.arrayOffset() + buf.position(), len);
        }
        return MemorySegment.ofBuffer(buf).asSlice(0, len);
    }

    private static SymbolLookup loadSystemZstd()
    {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String[] candidates;
        if (os.contains("linux")) {
            candidates = new String[] {"libzstd.so.1", "libzstd.so"};
        }
        else if (os.contains("mac") || os.contains("darwin")) {
            candidates = new String[] {
                    "libzstd.1.dylib",
                    "libzstd.dylib",
                    "/opt/homebrew/lib/libzstd.1.dylib",
                    "/usr/local/lib/libzstd.1.dylib"
            };
        }
        else if (os.contains("win")) {
            candidates = new String[] {"libzstd.dll", "zstd.dll"};
        }
        else {
            candidates = new String[] {"libzstd.so.1", "libzstd.so"};
        }

        Arena global = Arena.global();
        for (String name : candidates) {
            try {
                return SymbolLookup.libraryLookup(name, global);
            }
            catch (Throwable ignored) {
                // Try next candidate silently
            }
        }
        return null;
    }

    private static MethodHandle downcall(Linker linker, SymbolLookup lib, String name, FunctionDescriptor desc, Linker.Option... options)
    {
        return lib.find(name).map(addr -> linker.downcallHandle(addr, desc, options)).orElse(null);
    }

    private static ContextHandle allocContext(boolean compress)
    {
        if (!AVAILABLE) {
            return null;
        }
        try {
            MemorySegment ptr = compress
                    ? (MemorySegment) CREATE_CCTX.invokeExact()
                    : (MemorySegment) CREATE_DCTX.invokeExact();
            if (ptr.equals(MemorySegment.NULL)) {
                return null;
            }
            MethodHandle freer = compress ? FREE_CCTX : FREE_DCTX;
            ContextHandle handle = new ContextHandle(ptr);
            CLEANER.register(handle, () -> {
                try {
                    long ignored = (long) freer.invokeExact(ptr);
                }
                catch (Throwable ignored) {}
            });
            return handle;
        }
        catch (Throwable ignored) {
            return null;
        }
    }

    private static final class ContextHandle
    {
        final MemorySegment ptr;

        ContextHandle(MemorySegment ptr)
        {
            this.ptr = ptr;
        }
    }
}
