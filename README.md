# بهاء المياحي

تطبيق Android أصلي مبني باستخدام Kotlin وJetpack Compose، يعمل دون اتصال بالإنترنت ويحفظ القصائد والكتابات محلياً باستخدام Room.

## المزايا

- واجهة عربية واتجاه RTL، مع أقسام القصائد وأشعاري وكتاباتي.
- استيراد ملفات PDF وTXT، وإضافة النصوص وتصنيفها وحذفها.
- البحث باسم الشاعر أو عنوان القصيدة.
- حفظ البيانات محلياً لتبقى بعد إغلاق التطبيق.

## بناء نسخة Release

يتطلب JDK 17 وAndroid SDK 35 وGradle 8.9:

```sh
gradle assembleRelease
```

ينتج ملف APK في `app/build/outputs/apk/release/`. كما يبني GitHub Actions نسخة Release عند الدفع إلى `main`، ويمكن تنزيل APK من Artifact باسم `Bahaa-Almayahi-APK`.