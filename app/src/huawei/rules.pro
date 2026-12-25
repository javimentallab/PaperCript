# Optional parts of Huawei's purchase library: its usage statistics and the payment window
# for phones without Huawei's services. The library looks for them and does without.
-dontwarn com.huawei.hianalytics.**
-dontwarn com.huawei.hms.iapfull.**

# Two classes the ads library looks for: one exists only on Huawei's own phones and the other
# is its log.
-dontwarn com.huawei.android.app.PackageManagerEx
-dontwarn com.huawei.appgallery.log.LogAdaptor
