package com.tools.myvpnopen.sstp;

import java.io.IOException;

/** The server refused us, or broke the protocol: trying again would not help. */
final class SstpException extends IOException {
    SstpException(String message) {
        super(message);
    }
}
