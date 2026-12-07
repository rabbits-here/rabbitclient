package org.levimc.launcher.core.discord;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.browser.customtabs.CustomTabsIntent;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.levimc.launcher.BuildConfig;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Reads the Rabbit rank (member, booster or owner) from the account's Discord roles.
 *
 * <p>The launcher asks Discord over OAuth2 with PKCE: the browser grants
 * {@code guilds guilds.members.read}, the app receives the authorization code on a
 * loopback redirect, and then lists the guilds the account belongs to. The guild
 * owner gets the owner rank, a server booster ({@code premium_since}) gets the
 * booster rank and anyone else in the Rabbit Discord is a member. When the account
 * is signed out, not linked, not in the server, or whenever the lookup fails, the
 * rank stays unresolved and the manual badge rank is used instead.</p>
 *
 * <p>The OAuth2 client ID, the redirect URI and the guild invite are project-owned
 * inputs: {@code discord.client_id} in local.properties (or DISCORD_CLIENT_ID in
 * the environment) and {@code http://localhost:53682/discord-callback} registered
 * on the Discord application.</p>
 */
public final class DiscordRankService {
    public interface Callback {
        /** One of {@link InbuiltModManager#RANK_BADGE_MEMBER}, ..._BOOSTER or ..._OWNER; null when unresolved. */
        void onRank(@Nullable String rank);
    }

    public interface LinkCallback {
        void onLinked(@Nullable String rank, @Nullable Throwable error);
    }

    private static final String TAG = "DiscordRank";
    private static final String AUTH_URL = "https://discord.com/oauth2/authorize";
    private static final String TOKEN_URL = "https://discord.com/api/oauth2/token";
    private static final String API_BASE = "https://discord.com/api/v10";
    private static final String INVITE_CODE = "jsnzw4ueAt";
    public static final String REDIRECT_URI = "http://localhost:53682/discord-callback";
    private static final int LOOPBACK_PORT = 53682;
    private static final String SCOPES = "guilds guilds.members.read";
    private static final long LINK_TIMEOUT_MS = 180_000L;

    private static final String PREFS = "discord_rank";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_REFRESH_TOKEN = "refresh_token";
    private static final String KEY_EXPIRES_AT = "expires_at";
    private static final String KEY_GUILD_ID = "guild_id";
    private static final String KEY_RANK_PREFIX = "rank_";
    private static final String KEY_RANK_AT_PREFIX = "rank_at_";
    private static final long RANK_TTL_MS = 10L * 60L * 1000L;

    private static final OkHttpClient HTTP = new OkHttpClient();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "DiscordRank");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicBoolean LINKING = new AtomicBoolean(false);

    private DiscordRankService() {
    }

    /** Whether this build carries a Discord application ID to sign in with. */
    public static boolean isConfigured() {
        return BuildConfig.DISCORD_CLIENT_ID != null && !BuildConfig.DISCORD_CLIENT_ID.trim().isEmpty();
    }

    /** Whether a Discord account was linked on this device. */
    public static boolean isLinked(Context context) {
        return !TextUtils.isEmpty(prefs(context).getString(KEY_ACCESS_TOKEN, ""));
    }

    /**
     * Resolves the rank of {@code xuid} from Discord, answering from the short-lived
     * cache when possible. Calls back with null when the rank cannot be resolved.
     */
    public static void getRank(Context context, String xuid, Callback callback) {
        if (TextUtils.isEmpty(xuid)) {
            deliver(callback, null);
            return;
        }
        Context app = context.getApplicationContext();
        if (hasFreshRank(app, xuid)) {
            deliver(callback, cachedRank(app, xuid));
            return;
        }
        if (!isConfigured() || !isLinked(app)) {
            deliver(callback, null);
            return;
        }
        EXECUTOR.execute(() -> {
            String rank = null;
            boolean resolved = true;
            try {
                rank = fetchRank(app);
            } catch (UnauthorizedException unauthorized) {
                clearTokens(app);
                resolved = false;
            } catch (Throwable error) {
                Log.w(TAG, "Could not read the Discord rank", error);
                resolved = false;
            }
            if (resolved) storeRank(app, xuid, rank);
            deliver(callback, rank);
        });
    }

    /** Starts the Discord sign-in and stores the account's rank for the badge. */
    public static void link(Activity activity, LinkCallback callback) {
        if (callback == null) return;
        if (!isConfigured()) {
            MAIN.post(() -> callback.onLinked(null,
                    new IllegalStateException("No Discord application ID in this build")));
            return;
        }
        if (!LINKING.compareAndSet(false, true)) return;
        Context app = activity.getApplicationContext();
        EXECUTOR.execute(() -> {
            ServerSocket server = null;
            try {
                String verifier = randomToken(64);
                String state = randomToken(24);
                server = new ServerSocket(LOOPBACK_PORT, 1, InetAddress.getByName("127.0.0.1"));
                String url = authorizeUrl(verifier, state);
                MAIN.post(() -> openAuth(activity, url));
                String code = awaitCode(server, state);
                JsonObject tokens = postForm(TOKEN_URL, new FormBody.Builder()
                        .add("client_id", BuildConfig.DISCORD_CLIENT_ID)
                        .add("grant_type", "authorization_code")
                        .add("code", code)
                        .add("redirect_uri", REDIRECT_URI)
                        .add("code_verifier", verifier)
                        .build());
                if (saveTokens(app, tokens) == null) {
                    throw new IllegalStateException("Discord did not return an access token");
                }
                String rank = fetchRank(app);
                MAIN.post(() -> callback.onLinked(rank, null));
            } catch (Throwable error) {
                MAIN.post(() -> callback.onLinked(null, error));
            } finally {
                LINKING.set(false);
                if (server != null) {
                    try {
                        server.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    private static void deliver(Callback callback, @Nullable String rank) {
        if (callback == null) return;
        MAIN.post(() -> callback.onRank(rank));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean hasFreshRank(Context context, String xuid) {
        long at = prefs(context).getLong(KEY_RANK_AT_PREFIX + xuid, 0L);
        return at > 0L && System.currentTimeMillis() - at <= RANK_TTL_MS;
    }

    @Nullable
    private static String cachedRank(Context context, String xuid) {
        String rank = prefs(context).getString(KEY_RANK_PREFIX + xuid, "");
        return TextUtils.isEmpty(rank) ? null : rank;
    }

    private static void storeRank(Context context, String xuid, @Nullable String rank) {
        prefs(context).edit()
                .putString(KEY_RANK_PREFIX + xuid, rank == null ? "" : rank)
                .putLong(KEY_RANK_AT_PREFIX + xuid, System.currentTimeMillis())
                .apply();
    }

    private static void clearTokens(Context context) {
        prefs(context).edit()
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_REFRESH_TOKEN)
                .remove(KEY_EXPIRES_AT)
                .apply();
    }

    private static String authorizeUrl(String verifier, String state) throws Exception {
        return Uri.parse(AUTH_URL).buildUpon()
                .appendQueryParameter("client_id", BuildConfig.DISCORD_CLIENT_ID)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("code_challenge", challengeOf(verifier))
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("prompt", "consent")
                .build()
                .toString();
    }

    private static void openAuth(Activity activity, String url) {
        try {
            new CustomTabsIntent.Builder().build().launchUrl(activity, Uri.parse(url));
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(fallback);
        } catch (Exception error) {
            Log.w(TAG, "No browser to sign in to Discord with", error);
        }
    }

    private static String awaitCode(ServerSocket server, String expectedState) throws Exception {
        server.setSoTimeout((int) LINK_TIMEOUT_MS);
        long deadline = System.currentTimeMillis() + LINK_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            Socket socket;
            try {
                socket = server.accept();
            } catch (SocketTimeoutException timeout) {
                break;
            }
            try (Socket client = socket) {
                client.setSoTimeout(5_000);
                String query = readRequestQuery(client);
                String code = parameter(query, "code");
                String error = parameter(query, "error");
                respond(client, code != null && error == null);
                if (!TextUtils.isEmpty(error)) {
                    throw new IllegalStateException("Discord returned " + error);
                }
                if (TextUtils.isEmpty(code)) continue;
                if (!expectedState.equals(parameter(query, "state"))) {
                    throw new IllegalStateException("The Discord sign-in state did not match");
                }
                return code;
            }
        }
        throw new IllegalStateException("Discord sign-in timed out");
    }

    @Nullable
    private static String readRequestQuery(Socket socket) throws Exception {
        InputStream input = socket.getInputStream();
        StringBuilder line = new StringBuilder();
        int read;
        while ((read = input.read()) != -1) {
            char c = (char) read;
            if (c == '\n') break;
            if (c != '\r') line.append(c);
            if (line.length() > 4096) break;
        }
        String request = line.toString();
        int start = request.indexOf('?');
        if (start < 0) return null;
        int end = request.indexOf(" HTTP", start);
        String query = end > start ? request.substring(start + 1, end) : request.substring(start + 1);
        return query.trim();
    }

    private static void respond(Socket socket, boolean success) {
        try {
            String title = success ? "Rabbit Client is linked" : "Rabbit Client could not be linked";
            String body = success
                    ? "You can close this window and go back to Rabbit Client."
                    : "Close this window and try again from Rabbit Client.";
            String html = "<!doctype html><html><head><meta charset=\"utf-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                    + "<title>" + title + "</title></head>"
                    + "<body style=\"font-family:sans-serif;background:#0B0B12;color:#F4F4F7;"
                    + "display:flex;align-items:center;justify-content:center;height:100vh;margin:0\">"
                    + "<p style=\"max-width:22rem;text-align:center\">" + body + "</p></body></html>";
            byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
            OutputStream output = socket.getOutputStream();
            output.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            output.write(bytes);
            output.flush();
        } catch (Exception ignored) {
        }
    }

    @Nullable
    private static String parameter(@Nullable String query, String name) {
        if (TextUtils.isEmpty(query)) return null;
        for (String pair : query.split("&")) {
            int split = pair.indexOf('=');
            if (split <= 0) continue;
            if (!name.equals(pair.substring(0, split))) continue;
            try {
                return URLDecoder.decode(pair.substring(split + 1), StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    private static String randomToken(int length) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
        StringBuilder token = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            token.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return token.toString();
    }

    private static String challengeOf(String verifier) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(verifier.getBytes(StandardCharsets.US_ASCII));
        return android.util.Base64.encodeToString(hash,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
    }

    @Nullable
    private static String accessToken(Context context) throws Exception {
        SharedPreferences prefs = prefs(context);
        String token = prefs.getString(KEY_ACCESS_TOKEN, "");
        long expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L);
        if (!TextUtils.isEmpty(token) && expiresAt - System.currentTimeMillis() > 60_000L) {
            return token;
        }
        String refresh = prefs.getString(KEY_REFRESH_TOKEN, "");
        if (TextUtils.isEmpty(refresh)) return null;
        JsonObject tokens = postForm(TOKEN_URL, new FormBody.Builder()
                .add("client_id", BuildConfig.DISCORD_CLIENT_ID)
                .add("grant_type", "refresh_token")
                .add("refresh_token", refresh)
                .build());
        return saveTokens(context, tokens);
    }

    @Nullable
    private static String saveTokens(Context context, @Nullable JsonObject tokens) {
        if (tokens == null) return null;
        String access = optString(tokens, "access_token");
        if (TextUtils.isEmpty(access)) return null;
        long expiresIn = tokens.has("expires_in") && !tokens.get("expires_in").isJsonNull()
                ? tokens.get("expires_in").getAsLong()
                : 7L * 24L * 60L * 60L;
        SharedPreferences.Editor editor = prefs(context).edit()
                .putString(KEY_ACCESS_TOKEN, access)
                .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + expiresIn * 1000L);
        String refresh = optString(tokens, "refresh_token");
        if (!TextUtils.isEmpty(refresh)) editor.putString(KEY_REFRESH_TOKEN, refresh);
        editor.apply();
        return access;
    }

    /**
     * The guild owner keeps the owner rank, a server booster the booster rank and
     * everyone else in the Rabbit Discord the member rank. Null when the account is
     * not in the server.
     */
    @Nullable
    private static String fetchRank(Context context) throws Exception {
        String token = accessToken(context);
        if (TextUtils.isEmpty(token)) throw new UnauthorizedException();
        String guildId = rabbitGuildId(context, token);
        if (TextUtils.isEmpty(guildId)) return null;

        JsonElement guilds = getJson(API_BASE + "/users/@me/guilds", token);
        if (guilds == null || !guilds.isJsonArray()) return null;
        JsonObject guild = null;
        JsonArray list = guilds.getAsJsonArray();
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject candidate = element.getAsJsonObject();
            if (guildId.equals(optString(candidate, "id"))) {
                guild = candidate;
                break;
            }
        }
        if (guild == null) return null;
        if (guild.has("owner") && !guild.get("owner").isJsonNull() && guild.get("owner").getAsBoolean()) {
            return InbuiltModManager.RANK_BADGE_OWNER;
        }

        JsonElement member = getJson(API_BASE + "/users/@me/guilds/" + guildId + "/member", token);
        if (member == null || !member.isJsonObject()) return null;
        JsonObject profile = member.getAsJsonObject();
        if (profile.has("premium_since") && !profile.get("premium_since").isJsonNull()) {
            return InbuiltModManager.RANK_BADGE_BOOSTER;
        }
        return InbuiltModManager.RANK_BADGE_MEMBER;
    }

    @Nullable
    private static String rabbitGuildId(Context context, @Nullable String token) throws Exception {
        SharedPreferences prefs = prefs(context);
        String cached = prefs.getString(KEY_GUILD_ID, "");
        if (!TextUtils.isEmpty(cached)) return cached;
        JsonElement invite = getJson(API_BASE + "/invites/" + INVITE_CODE, token);
        if (invite == null || !invite.isJsonObject()) return null;
        JsonObject json = invite.getAsJsonObject();
        if (!json.has("guild") || !json.get("guild").isJsonObject()) return null;
        String id = optString(json.getAsJsonObject("guild"), "id");
        if (!TextUtils.isEmpty(id)) prefs.edit().putString(KEY_GUILD_ID, id).apply();
        return id;
    }

    @Nullable
    private static JsonElement getJson(String url, @Nullable String token) throws Exception {
        Request.Builder request = new Request.Builder().url(url);
        if (!TextUtils.isEmpty(token)) request.header("Authorization", "Bearer " + token);
        try (Response response = HTTP.newCall(request.build()).execute()) {
            if (response.code() == 401) throw new UnauthorizedException();
            if (!response.isSuccessful() || response.body() == null) return null;
            return JsonParser.parseString(response.body().string());
        }
    }

    @Nullable
    private static JsonObject postForm(String url, FormBody body) throws Exception {
        Request request = new Request.Builder().url(url).post(body).build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                Log.w(TAG, "Discord answered the token request with HTTP " + response.code());
                return null;
            }
            JsonElement parsed = JsonParser.parseString(response.body().string());
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        }
    }

    private static String optString(JsonObject json, String name) {
        if (json == null || !json.has(name) || json.get(name).isJsonNull()) return "";
        try {
            return json.get(name).getAsString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static final class UnauthorizedException extends Exception {
        UnauthorizedException() {
            super("The Discord account needs to be linked again");
        }
    }
}
