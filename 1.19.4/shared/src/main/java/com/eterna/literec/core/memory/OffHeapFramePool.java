package com.eterna.literec.core.memory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class OffHeapFramePool implements AutoCloseable {
    private static final int MIN_POOL_MB = 24;
    private static final int MIN_SLOTS = 3;
    private static final int MAX_SLOTS = 240;
    private static final int INITIAL_LAZY_SLOTS = 3;

    private static final Object UNSAFE;
    private static final Method INVOKE_CLEANER;

    static {
        Object unsafe = null;
        Method cleaner = null;
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field f = unsafeClass.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = f.get(null);
            cleaner = unsafeClass.getMethod("invokeCleaner", ByteBuffer.class);
        } catch (Throwable ignored) {
        }
        UNSAFE = unsafe;
        INVOKE_CLEANER = cleaner;
    }

    private final int maxPoolBytes;
    private final int slotBytes;
    private final int maxSlotCount;
    private final BlockingQueue<FrameSlot> freeQueue;
    private final BlockingQueue<FrameSlot> encodedQueue;
    private final ConcurrentLinkedQueue<FrameSlot> allAllocated = new ConcurrentLinkedQueue<>();
    private final AtomicInteger allocatedSlots = new AtomicInteger(0);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public OffHeapFramePool(int configuredMegabytes, int frameBytes) {
        this.maxPoolBytes = Math.max(MIN_POOL_MB, configuredMegabytes) * 1024 * 1024;
        this.slotBytes = Math.max(4, frameBytes);
        int computedSlots = Math.max(MIN_SLOTS, Math.min(MAX_SLOTS, this.maxPoolBytes / this.slotBytes));
        this.maxSlotCount = computedSlots;
        this.freeQueue = new ArrayBlockingQueue<>(computedSlots);
        this.encodedQueue = new ArrayBlockingQueue<>(computedSlots);

        // Lazy allocation: only reserve a tiny initial ring upfront; grow on demand if the encoder falls behind.
        int prealloc = Math.min(INITIAL_LAZY_SLOTS, computedSlots);
        for (int i = 0; i < prealloc; i++) {
            FrameSlot slot = allocateNewSlot();
            if (slot != null) {
                this.freeQueue.offer(slot);
            }
        }
    }

    private FrameSlot allocateNewSlot() {
        if (this.closed.get()) {
            return null;
        }
        while (true) {
            int current = this.allocatedSlots.get();
            if (current >= this.maxSlotCount) {
                return null;
            }
            if (this.allocatedSlots.compareAndSet(current, current + 1)) {
                try {
                    FrameSlot slot = new FrameSlot(this.slotBytes);
                    this.allAllocated.offer(slot);
                    return slot;
                } catch (OutOfMemoryError err) {
                    this.allocatedSlots.decrementAndGet();
                    return null;
                }
            }
        }
    }

    public FrameSlot acquireFreeSlot() {
        if (this.closed.get()) {
            return null;
        }
        FrameSlot slot = this.freeQueue.poll();
        if (slot == null) {
            slot = allocateNewSlot();
        }
        if (slot != null) {
            slot.buffer.clear();
        }
        return slot;
    }

    public void submitFilledSlot(FrameSlot slot) {
        if (slot == null) {
            return;
        }
        if (this.closed.get()) {
            return;
        }
        if (!this.encodedQueue.offer(slot)) {
            this.freeQueue.offer(slot);
        }
    }

    public FrameSlot pollFilledSlot(long timeoutMs) throws InterruptedException {
        return this.encodedQueue.poll(timeoutMs, TimeUnit.MILLISECONDS);
    }

    public void releaseSlot(FrameSlot slot) {
        if (slot == null || this.closed.get()) {
            return;
        }
        slot.buffer.clear();
        this.freeQueue.offer(slot);
    }

    public int getSlotCount() {
        return this.maxSlotCount;
    }

    public int getAllocatedSlotCount() {
        return this.allocatedSlots.get();
    }

    public int getMaxSlotCount() {
        return this.maxSlotCount;
    }

    public int getAllocatedMegabytes() {
        return (int) Math.round((double) this.allocatedSlots.get() * (double) this.slotBytes / 1048576.0);
    }

    public int getMaxMegabytes() {
        return (int) Math.round((double) this.maxSlotCount * (double) this.slotBytes / 1048576.0);
    }

    public int getQueuedFrames() {
        return this.encodedQueue.size();
    }

    @Override
    public void close() {
        if (!this.closed.compareAndSet(false, true)) {
            return;
        }
        this.freeQueue.clear();
        this.encodedQueue.clear();
        FrameSlot slot;
        while ((slot = this.allAllocated.poll()) != null) {
            freeDirectBuffer(slot.buffer);
        }
        this.allocatedSlots.set(0);
    }

    public static void freeDirectBuffer(ByteBuffer buffer) {
        if (buffer == null || !buffer.isDirect()) {
            return;
        }
        if (UNSAFE != null && INVOKE_CLEANER != null) {
            try {
                INVOKE_CLEANER.invoke(UNSAFE, buffer);
            } catch (Throwable ignored) {
            }
        }
    }

    public static final class FrameSlot {
        public final ByteBuffer buffer;
        /** Video frame index at which this picture appears. */
        public volatile long index;

        FrameSlot(int bytes) {
            this.buffer = ByteBuffer.allocateDirect(bytes);
        }
    }
}
