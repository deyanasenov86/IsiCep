package com.isicep.watch;

/** Midea C3 (ısı pompası) çerçeveleri. 0.5 sürümüyle birebir aynı davranış. */
public final class Protocol {
    private Protocol() {
    }

    public static byte[] frame(int type, int sub, byte[] body) {
        return frame(type, sub, body, 0);
    }

    public static byte[] frame(int type, int sub, byte[] body, int version) {
        int length = body.length + 12;
        byte[] out = new byte[length];
        out[0] = (byte) 0xAA;
        int last = length - 1;
        out[1] = (byte) last;
        out[2] = (byte) 0xC3;
        out[8] = (byte) version;
        out[9] = (byte) type;
        out[10] = (byte) sub;
        System.arraycopy(body, 0, out, 11, body.length);
        int sum = 0;
        for (int i = 1; i < last; i++) {
            sum += out[i] & 0xFF;
        }
        out[last] = (byte) -sum;
        return out;
    }

    public static State parse(byte[] reply) {
        if (reply.length >= 36
                && (reply[0] & 0xFF) == 0xAA
                && (reply[2] & 0xFF) == 0xC3
                && (reply[1] & 0xFF) == reply.length - 1
                && (reply[10] & 0xFF) == 1) {
            int sum = 0;
            for (int i = 1; i < reply.length; i++) {
                sum += reply[i] & 0xFF;
            }
            if ((sum & 0xFF) != 0) {
                throw new IllegalArgumentException("Cihaz yanıtının doğrulaması başarısız.");
            }
            int type = reply[9] & 0xFF;
            if (type != 2 && type != 3 && type != 4 && type != 5) {
                throw new IllegalArgumentException("Yanıt türü desteklenmiyor.");
            }
            int[] body = new int[reply.length - 12];
            for (int i = 0; i < body.length; i++) {
                body[i] = reply[i + 11] & 0xFF;
            }
            return new State(body, reply[8] & 0xFF);
        }
        throw new IllegalArgumentException("Beklenen C3 durum yanıtı alınamadı.");
    }

    public static final class State {
        public final int[] body;
        public final int capabilities;
        public final int dhw;
        public final int error;
        public final int flags;
        public final int max;
        public final int min;
        public final int mode;
        public final int options;
        public final int protocolVersion;
        public final int room2;
        public final boolean roomMode;
        public final int z1;
        public final int z2;

        State(int[] body, int protocolVersion) {
            this.protocolVersion = protocolVersion;
            this.body = body;
            flags = body[0];
            capabilities = body[1];
            options = body[2];
            mode = body[3];
            z1 = body[5];
            z2 = body[6];
            dhw = body[7];
            room2 = body[8];
            roomMode = (body[1] & 16) == 0;
            if (roomMode) {
                min = body[18];
                max = body[17];
            } else if (mode == 2) {
                min = body[12];
                max = body[11];
            } else {
                min = body[10];
                max = body[9];
            }
            error = body[22];
        }

        public boolean power() {
            return (flags & 1) != 0;
        }

        /** Oda modunda değerler yarım derece adımlıdır. */
        public int unit() {
            return roomMode ? 2 : 1;
        }

        public boolean inRange(double target) {
            double raw = target * unit();
            return min > 0 && max >= min && raw >= min && raw <= max;
        }

        public double target() {
            return roomMode ? room2 / 2.0 : z1;
        }

        public byte[] set(Boolean power, Double target, Integer newMode) {
            int m = newMode != null ? newMode : mode;
            if (m != 2 && m != 3) {
                throw new IllegalStateException("Bu çalışma modu henüz desteklenmiyor.");
            }
            if (target != null && !inRange(target)) {
                throw new IllegalArgumentException("Sıcaklık cihazın bildirdiği sınırların dışında.");
            }
            int out0 = flags & 7;
            if (power != null) {
                out0 = power ? (out0 | 1) : (out0 & ~1);
            }
            int extra = ((flags & 8) != 0 ? 1 : 0)
                    | ((flags & 16) != 0 ? 2 : 0)
                    | ((flags & 32) != 0 ? 4 : 0)
                    | ((flags & 64) != 0 ? 8 : 0);
            int zone1 = (target != null && !roomMode) ? (int) Math.round(target) : z1;
            int room = (target != null && roomMode) ? (int) Math.round(target * 2.0) : room2;
            byte[] body = {
                    (byte) out0,
                    (byte) m,
                    (byte) zone1,
                    (byte) z2,
                    (byte) dhw,
                    (byte) room,
                    (byte) extra
            };
            return frame(2, 1, body, protocolVersion);
        }
    }
}
