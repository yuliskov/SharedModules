package com.liskovsoft.sharedutils.helpers;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.NameNotFoundException;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.res.Resources.NotFoundException;
import android.net.Uri;
import android.os.Build.VERSION;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.mylogger.Log;

import java.util.ArrayList;
import java.util.List;

public class AppInfoHelpers {
    private static final String TAG = AppInfoHelpers.class.getSimpleName();
    private static int sRealSdkVersion = -1;
    private static Boolean sIsAndroidTVLauncher;

    public static String getAppVersion(Context context) {
        return formatAppVersion(getAppVersionName(context), getActivityLabel(context));
    }

    public static String getAppVersionRobust(Context context, String launchActivityName) {
        return formatAppVersion(getAppVersionName(context), getActivityLabelRobust(context, launchActivityName));
    }

    private static String formatAppVersion(String version, String label) {
        return String.format("%s (%s)", version, label);
    }

    public static String getActivityLabelRobust(Context context, String launchActivityName) {
        return getActivityLabel(context, launchActivityName);
    }

    @SuppressWarnings("deprecation")
    public static int getAppVersionCode(Context context) {
        PackageInfo packageInfo = getPackageInfo(context);
        if (packageInfo != null) {
            return packageInfo.versionCode;
            // modern version
            //return (int) PackageInfoCompat.getLongVersionCode(packageInfo);
        }

        return -1;
    }

    public static String getAppVersionName(Context context) {
        PackageInfo packageInfo = getPackageInfo(context);
        if (packageInfo != null) {
            return packageInfo.versionName;
        }

        return null;
    }

    public static String getAppLabel(Context context) {
        PackageInfo packageInfo = getPackageInfo(context);

        if (packageInfo != null) {
            return packageInfo.applicationInfo.loadLabel(context.getPackageManager()).toString();
        }

        return null;
    }

    private static PackageInfo getPackageInfo(Context context) {
        try {
            return context
                    .getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
        } catch (NameNotFoundException e) {
            Log.d(TAG, e);
            e.printStackTrace();
        }

        return null;
    }

    public static String getActivityLabel(Context context) {
        return getActivityLabel(context, (String) null);
    }

    public static String getActivityLabel(Context context, String cls) {
        if (cls != null) {
            return getActivityLabel(context, new ComponentName(context, cls));
        } else if (context instanceof Activity) {
            Activity activity = (Activity) context;
            return getActivityLabel(context, activity.getComponentName());
        }

        return null;
    }

    private static String getActivityLabel(Context context, ComponentName name) {
        PackageManager pm = context.getPackageManager();

        ActivityInfo info = null;
        String label = "No Label";

        try {
            info = pm.getActivityInfo(name, PackageManager.GET_META_DATA);
            label = context.getResources().getString(info.labelRes);
        } catch (NameNotFoundException | NotFoundException e) {
            if (info != null) {
                if (info.metaData != null && info.metaData.containsKey("AppLabel")) {
                    label = info.metaData.getString("AppLabel");
                } else {
                    label = Helpers.getSimpleClassName(info.name); // label not found, return simple class name
                }
            }
        }

        return label;
    }

    public static ActivityInfo getActivityInfo(Context ctx, ComponentName componentName) {
        ActivityInfo ai = null;
        try {
            ai = ctx.getPackageManager().getActivityInfo(componentName, PackageManager.GET_META_DATA);
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
        }
        return ai;
    }

    public static ProviderInfo getProviderInfo(Context ctx, ComponentName componentName) {
        ProviderInfo ai = null;
        try {
            ai = ctx.getPackageManager().getProviderInfo(componentName, PackageManager.GET_META_DATA);
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
        }
        return ai;
    }

    public static ActivityInfo[] getActivityList(Context context) {
        PackageManager pm = context.getPackageManager();

        ActivityInfo[] list = null;

        try {
            PackageInfo info = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_ACTIVITIES);
            list = info.activities;
        } catch (NameNotFoundException e) {
            e.printStackTrace();
        }

        return list;
    }

    public static boolean isActivityExists(Context context, String actName) {
        ActivityInfo[] list = getActivityList(context);

        if (list != null) {
            for (ActivityInfo activityInfo : list) {
                if (activityInfo.name.contains(actName)) {
                    return true;
                }
            }
        }

        return false;
    }

    public static String getMainActivityName(Context context) {
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());

        return intent != null && intent.getComponent() != null ? intent.getComponent().getClassName() : null;
    }

    private static int getTargetSdkVersion(Context context) {
        return context.getApplicationInfo().targetSdkVersion;
    }

    public static int getRealSdkVersion(Context context) {
        if (sRealSdkVersion == -1) {
            sRealSdkVersion = Math.min(getTargetSdkVersion(context), VERSION.SDK_INT);
        }

        return sRealSdkVersion;
    }

    /**
     * Check that the app could be easily uninstalled without root.
     */
    public static boolean isUserApp(PackageInfo info) {
        if (info != null && info.applicationInfo != null) {
            ApplicationInfo ai = info.applicationInfo;
            int mask = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            return (ai.flags & mask) == 0;
        }

        return false;
    }

    /**
     * Find all packages starting for specified name
     * @param context ctx
     * @param pkgPrefix starts with
     * @return packages or empty list if not found
     */
    public static List<String> findPackagesByPrefix(Context context, String pkgPrefix) {
        List<String> pkgNames = new ArrayList<>();

        for (ApplicationInfo info : getInstalledPackages(context)) {
            if (info.packageName != null && info.packageName.startsWith(pkgPrefix)) {
                pkgNames.add(info.packageName);
            }
        }

        return pkgNames;
    }

    private static boolean isPackageExists(Context context, String pkgName) {
        PackageInfo packageInfo = getPackageInfo(context, pkgName);

        return packageInfo != null;
    }

    private static int getPackageVersionCode(Context context, String pkgName) {
        PackageInfo packageInfo = getPackageInfo(context, pkgName);
        return packageInfo != null ? packageInfo.versionCode : -1;
    }

    @Nullable
    private static PackageInfo getPackageInfo(Context context, String pkgName) {
        PackageManager manager = context.getPackageManager();
        PackageInfo packageInfo = null;

        try {
            packageInfo = manager.getPackageInfo(pkgName, PackageManager.GET_META_DATA);
        } catch (NameNotFoundException e) {
            // NOP
        }

        return packageInfo;
    }

    public static void removePackage(Context context, String pkgName) {
        Intent intent = new Intent(Intent.ACTION_UNINSTALL_PACKAGE);
        intent.setData(Uri.parse("package:" + pkgName));
        context.startActivity(intent);
    }

    public static void removePackageAndGetResult(Activity context, String pkgName) {
        Intent intent = new Intent(Intent.ACTION_UNINSTALL_PACKAGE);
        intent.setData(Uri.parse("package:" + pkgName));
        context.startActivityForResult(intent, Helpers.REMOVE_PACKAGE_CODE);
    }

    // NOTE: as of Oreo you must also add the REQUEST_INSTALL_PACKAGES permission to your manifest. Otherwise it just silently fails
    public static void installPackage(Context context, String packagePath) {
        if (packagePath == null || context == null) {
            return;
        }

        Uri file = FileHelpers.getFileUri(context, packagePath);

        if (file == null) {
            return;
        }

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(file, "application/vnd.android.package-archive");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION); // without this flag android returned a intent error!

        try {
            context.getApplicationContext().startActivity(intent);
        } catch (ActivityNotFoundException | NullPointerException e) {
            // NullPointerException: Attempt to get length of null array
            e.printStackTrace();
        }
    }

    public static List<ApplicationInfo> getInstalledPackages(Context context) {
        final PackageManager pm = context.getPackageManager();
        //get a list of installed apps.

        return pm.getInstalledApplications(PackageManager.GET_META_DATA);
    }

    public static List<String> getInstalledPackagesWithMainActivity(Context context) {
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> pkgAppsList = context.getPackageManager().queryIntentActivities(mainIntent, 0);
        List<String> result = new ArrayList<>();
        for (ResolveInfo info : pkgAppsList) {
            result.add(info.activityInfo.packageName);
        }

        return result;
    }

    public static boolean isAndroidTV(Context context) {
        PackageManager pm = context.getPackageManager();

        if (VERSION.SDK_INT <= 21) {
            return false;
        }

        return (pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
                || pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK));
    }

    public static boolean isAndroidTVLauncher(Context context) {
        if (sIsAndroidTVLauncher != null) {
            return sIsAndroidTVLauncher;
        }

        sIsAndroidTVLauncher =
                isPackageExists(context, "com.amazon.tv.leanbacklauncher") // port of the official Android TV launcher (https://github.com/tsynik/LeanbackLauncher)
                        ||  isPackageExists(context, "com.google.android.leanbacklauncher")
                        ||  isPackageExists(context, "com.google.android.tvlauncher") // Android TV 10
                        ||  isPackageExists(context, "com.google.android.apps.tv.launcherx") // Google TV Home
                        ||  isPackageExists(context, "com.spocky.projengmenu") // Projectivity launcher
                        ||  isPackageExists(context, "com.tv.leanback.launcher"); // custom vendor tv launcher

        return sIsAndroidTVLauncher;
    }

    public static boolean isGoogleTVLauncher(Context context) {
        String pkgName = "com.google.android.apps.tv.launcherx";
        //int pkgVersionCode = 413515; // 557827
        //return isPackageExists(context, pkgName) && getPackageVersionCode(context, pkgName) >= pkgVersionCode;
        return isPackageExists(context, pkgName);
    }

    //public static boolean isAndroidTVRecommendations(Context context) {
    //    return isPackageExists(context, "com.google.android.leanbacklauncher.recommendations");
    //}

    public static boolean isATVChannelsSupported(Context context) {
        return VERSION.SDK_INT >= 26 && isAndroidTVLauncher(context);
    }

    public static boolean isATVRecommendationsSupported(Context context) {
        boolean isApiSupported = VERSION.SDK_INT >= 21 && VERSION.SDK_INT < 26;
        return isApiSupported && (isAndroidTVLauncher(context) || DeviceHelpers.isAmazonFireTVDevice());
    }
}
