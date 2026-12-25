package com.tools.myvpnopen.sstp;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The tun interface together with the thread that reads it. It outlives single
 * connections: while there is none, packets are dropped rather than leaked.
 */
final class TunDevice {

    interface Sink {
        void send(byte[] packet, int length);
    }

    private static final int MAX_PACKET = 32767;

    private final ParcelFileDescriptor tun;
    private final FileOutputStream out;
    /** Closing a descriptor does not wake a thread that waits for it; this does. */
    private final FileDescriptor[] wake;
    private final Thread reader;

    TunDevice(ParcelFileDescriptor tun, Sink sink) throws IOException {
        this.tun = tun;
        this.out = new FileOutputStream(tun.getFileDescriptor());
        try {
            wake = Os.pipe();
        } catch (ErrnoException e) {
            tun.close();
            throw new IOException(e);
        }
        reader = new Thread(() -> read(sink), "sstp-tun");
        reader.start();
    }

    void write(byte[] b, int off, int len) throws IOException {
        out.write(b, off, len);
    }

    private void read(Sink sink) {
        FileDescriptor fd = tun.getFileDescriptor();
        StructPollfd data = new StructPollfd();
        data.fd = fd;
        data.events = (short) OsConstants.POLLIN;
        StructPollfd stop = new StructPollfd();
        stop.fd = wake[0];
        stop.events = (short) OsConstants.POLLIN;
        byte[] packet = new byte[MAX_PACKET];
        try {
            while (true) {
                try {
                    Os.poll(new StructPollfd[]{data, stop}, -1);
                    if (stop.revents != 0) return;
                    int n = Os.read(fd, packet, 0, packet.length);
                    if (n > 0) sink.send(packet, n);
                } catch (ErrnoException e) {
                    if (e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR) return;
                }
            }
        } catch (IOException e) {
            // Os.read() declares it; the device is gone.
        }
    }

    void close() {
        try {
            Os.close(wake[1]);
        } catch (ErrnoException ignored) {
            // The reader ends anyway when the tun device goes away.
        }
        try {
            reader.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            tun.close();
            Os.close(wake[0]);
        } catch (IOException | ErrnoException ignored) {
            // Nothing left to release.
        }
    }
}
