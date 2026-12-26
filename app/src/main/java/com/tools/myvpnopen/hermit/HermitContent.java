package com.tools.myvpnopen.hermit;

import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.vpn.VpnProtocol;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** What is inside the envelope: length of the JSON, the JSON, the image. */
public final class HermitContent {

    private HermitContent() {
    }

    /** @param server with its {@link Server#hermit} */
    public static byte[] write(Server server) {
        try {
            byte[] json = new JSONObject()
                    .put("protocol", server.protocol.name())
                    .put("name", server.name)
                    .put("server", secrets(server))
                    .toString().getBytes(StandardCharsets.UTF_8);
            byte[] image = server.hermit.image == null ? new byte[0] : server.hermit.image;
            return ByteBuffer.allocate(4 + json.length + image.length).putInt(json.length).put(json).put(image).array();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Server read(byte[] content) throws HermitBox.BoxException {
        try {
            ByteBuffer in = ByteBuffer.wrap(content);
            int length = in.getInt();
            if (length < 0 || length > in.remaining()) throw new HermitBox.BoxException(HermitBox.Problem.DAMAGED);
            byte[] json = new byte[length];
            in.get(json);
            byte[] image = in.hasRemaining() ? new byte[in.remaining()] : null;
            if (image != null) in.get(image);
            JSONObject o = new JSONObject(new String(json, StandardCharsets.UTF_8));
            Server s = new Server(VpnProtocol.valueOf(o.getString("protocol")));
            s.name = o.getString("name");
            readSecrets(s, o.getJSONObject("server"), image);
            return s;
        } catch (BufferUnderflowException e) {
            throw new HermitBox.BoxException(HermitBox.Problem.DAMAGED);
        } catch (JSONException | IllegalArgumentException e) {
            // It was sealed correctly, so a newer version of the app wrote it.
            throw new HermitBox.BoxException(HermitBox.Problem.NEWER);
        }
    }

    /** Everything about the server but its name and the image. */
    public static JSONObject secrets(Server s) throws JSONException {
        return new JSONObject().put("config", s.config).put("user", s.user).put("password", s.password)
                .put("keyPassword", s.keyPassword).put("legacy", s.legacy).put("pin", s.pin).put("path", s.path)
                .put("rules", s.hermit.toJson());
    }

    public static void readSecrets(Server s, JSONObject o, byte[] image) throws JSONException {
        s.hermit = HermitRules.fromJson(o.getJSONObject("rules"), image);
        s.config = o.getString("config");
        s.user = o.optString("user");
        s.password = o.optString("password");
        s.keyPassword = o.optString("keyPassword");
        s.legacy = o.optBoolean("legacy");
        s.pin = o.optString("pin");
        s.path = o.optString("path");
    }
}
