/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.List;

/**
 * Read-only Binder bridge executed with app_process as root, NOT inside the app UID.
 * Uses the requested user's PackageManager metadata, including adopted-storage paths.
 * No hidden-API exemptions, permissions or package state are changed. Unknown APIs fail closed.
 */
public final class ProfileProbe {
    private static Object service(String name, String iface) throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
        if (binder == null) throw new IllegalStateException("Missing service: " + name);
        return Class.forName(iface + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private static Object call(Object service, String iface, String name, Class<?>[] types, Object... args)
            throws Exception {
        return Class.forName(iface).getMethod(name, types).invoke(service, args);
    }

    private static final String UM = "android.os.IUserManager";
    private static final String PM = "android.content.pm.IPackageManager";

    private static JSONObject user(Object um, int id) throws Exception {
        Object info = call(um, UM, "getUserInfo", new Class<?>[]{int.class}, id);
        if (info == null) throw new IllegalArgumentException("User no longer exists");
        Class<?> cls = info.getClass();
        if (cls.getField("partial").getBoolean(info)) throw new IllegalStateException("Partial user");
        JSONObject result = new JSONObject();
        if (cls.getField("id").getInt(info) != id) throw new IllegalStateException("Wrong user metadata");
        result.put("id", id);
        result.put("serial", cls.getField("serialNumber").getInt(info));
        Object name = cls.getField("name").get(info);
        result.put("name", name == null ? "User " + id : name.toString());
        result.put("unlocked", call(um, UM, "isUserUnlocked", new Class<?>[]{int.class}, id));
        return result;
    }

    private static Object packageCall(Object pm, String name, int userId, String pkg) throws Exception {
        long flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        flags |= PackageManager.GET_PERMISSIONS;
        Class<?> flagType = Build.VERSION.SDK_INT >= 33 ? long.class : int.class;
        Object flagValue;
        if (flagType == long.class) flagValue = Long.valueOf(flags);
        else flagValue = Integer.valueOf((int) flags);
        if (pkg == null) return call(pm, PM, name, new Class<?>[]{flagType, int.class}, flagValue, userId);
        return call(pm, PM, name, new Class<?>[]{String.class, flagType, int.class}, pkg, flagValue, userId);
    }

    private static boolean installed(ApplicationInfo ai) {
        return ai != null && (ai.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
    }

    private static boolean thirdParty(PackageInfo pi) {
        ApplicationInfo ai = pi.applicationInfo;
        // Exclude system/shared-service UIDs even if an OEM omits FLAG_SYSTEM.
        return installed(ai) && (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                && ai.uid % 100000 >= 10000 && pi.sharedUserId == null;
    }

    private static boolean samePackage(PackageInfo pi, String expected) {
        return expected.equals(pi.packageName);
    }

    private static JSONObject target(PackageInfo pi, JSONObject user) throws Exception {
        ApplicationInfo ai = pi.applicationInfo;
        if (ai == null || ai.uid / 100000 != user.getInt("id"))
            throw new IllegalStateException("PackageManager returned wrong user");
        JSONObject result = new JSONObject();
        result.put("user", user);
        result.put("packageName", pi.packageName);
        result.put("uid", ai.uid);
        result.put("versionCode", Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        result.put("versionName", pi.versionName == null ? "" : pi.versionName);
        result.put("firstInstallTime", pi.firstInstallTime);
        // credentialProtectedDataDir is hidden from SDK stubs. dataDir may instead
        // point at DE for defaultToDeviceProtectedStorage apps; never guess CE.
        String ce = (String) ApplicationInfo.class.getField("credentialProtectedDataDir").get(ai);
        if (ce == null || ce.isEmpty()) throw new IllegalStateException("Missing CE path");
        result.put("ce", ce);
        result.put("de", ai.deviceProtectedDataDir == null ? "" : ai.deviceProtectedDataDir);
        JSONArray apks = new JSONArray();
        apks.put(ai.sourceDir);
        if (ai.splitSourceDirs != null) for (String path : ai.splitSourceDirs) apks.put(path);
        result.put("apks", apks);
        JSONArray signers = new JSONArray();
        Signature[] signatures = Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null
                ? pi.signingInfo.getApkContentsSigners() : pi.signatures;
        if (signatures != null) for (Signature signature : signatures) {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray());
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            signers.put(hex.toString());
        }
        result.put("signers", signers);
        JSONArray permissions = new JSONArray();
        if (pi.requestedPermissions != null && pi.requestedPermissionsFlags != null) {
            for (int i = 0; i < pi.requestedPermissions.length; i++) {
                if ((pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0)
                    permissions.put(pi.requestedPermissions[i]);
            }
        }
        result.put("permissions", permissions);
        return result;
    }

    private static List<?> users(Object um) throws Exception {
        for (Method m : Class.forName(UM).getMethods()) {
            if (!m.getName().equals("getUsers")) continue;
            boolean booleans = m.getParameterTypes().length > 0;
            for (Class<?> p : m.getParameterTypes()) booleans &= p == boolean.class;
            if (!booleans) continue;
            Object[] flags = new Object[m.getParameterTypes().length];
            java.util.Arrays.fill(flags, Boolean.TRUE);
            return (List<?>) m.invoke(um, flags);
        }
        throw new NoSuchMethodException("IUserManager.getUsers");
    }

    private static void stillUnlocked(Object um, JSONObject before) throws Exception {
        JSONObject after = user(um, before.getInt("id"));
        if (!after.getBoolean("unlocked") || after.getInt("serial") != before.getInt("serial"))
            throw new IllegalStateException("User became locked or was recreated");
    }

    /** One process and one package lookup per unlocked user, never a full application catalog. */
    private static JSONObject copies(Object um, String pkg) throws Exception {
        Object pm = service("package", PM);
        JSONArray targets = new JSONArray(), userList = new JSONArray(), messages = new JSONArray();
        for (Object info : users(um)) {
            int id = info.getClass().getField("id").getInt(info);
            try {
                JSONObject u = user(um, id);
                userList.put(u);
                if (!u.getBoolean("unlocked")) {
                    messages.put("User " + id + " is locked/stopped.");
                    continue;
                }
                PackageInfo pi = (PackageInfo) packageCall(pm, "getPackageInfo", id, pkg);
                if (pi == null || !thirdParty(pi)) continue;
                if (!samePackage(pi, pkg)) throw new IllegalStateException("Wrong package metadata");
                JSONObject t = target(pi, u);
                stillUnlocked(um, u);
                targets.put(t);
            } catch (Exception e) {
                messages.put("User " + id + ": " + (e.getCause() == null ? e : e.getCause()));
            }
        }
        return new JSONObject().put("users", userList).put("targets", targets).put("messages", messages);
    }

    public static void main(String[] args) {
        try {
            if (Process.myUid() != 0) throw new SecurityException("Read-only profile probe requires root");
            Object um = service("user", UM);
            JSONArray output = new JSONArray();
            if (args.length == 1 && args[0].equals("users")) {
                for (Object info : users(um)) {
                    int id = info.getClass().getField("id").getInt(info);
                    output.put(user(um, id));
                }
            } else if (args.length == 2 && args[0].equals("copies")) {
                System.out.println("NEO_PROFILES_V1=" + copies(um, args[1]));
                return;
            } else if ((args.length == 2 || args.length == 3) && args[0].equals("apps")) {
                int id = Integer.parseInt(args[1]);
                if (id < 0) throw new IllegalArgumentException("Negative user");
                JSONObject u = user(um, id);
                if (!u.getBoolean("unlocked")) throw new IllegalStateException("User is locked or stopped");
                Object pm = service("package", PM);
                List<?> packages;
                if (args.length == 3) {
                    Object pi = packageCall(pm, "getPackageInfo", id, args[2]);
                    if (pi == null) throw new IllegalArgumentException("Package is not installed for user " + id);
                    packages = java.util.Collections.singletonList(pi);
                } else {
                    Object slice = packageCall(pm, "getInstalledPackages", id, null);
                    packages = (List<?>) slice.getClass().getMethod("getList").invoke(slice);
                }
                for (Object value : packages) {
                    PackageInfo pi = (PackageInfo) value;
                    // This first profile backend deliberately excludes system/shared-service packages.
                    if (!thirdParty(pi) || (args.length == 3 && !samePackage(pi, args[2]))) continue;
                    output.put(target(pi, u));
                }
                // Do not silently return a partly stale catalog when the user was locked mid-query.
                stillUnlocked(um, u);
            } else throw new IllegalArgumentException("Expected users | copies PACKAGE | apps USER [PACKAGE]");
            System.out.println("NEO_PROFILES_V1=" + output);
        } catch (Throwable e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            System.err.println("Profile discovery failed: " + cause);
            System.exit(1);
        }
    }
}
