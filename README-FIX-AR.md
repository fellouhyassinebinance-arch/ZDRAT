# إصلاح مشكلة التوقيع — ZDRAT 1.69

## المشكلة اللي ظهرت في الصورة

```
فشل غير متوقع: java.io.FileNotFoundException: signing-legacy.p12
```

الخطأ بيطلع **قبل** ما خطوات الدمج تبدأ (كل الخطوات بتفضل دايرة رمادية)،
لأن التطبيق بيجهّز مفتاح التوقيع قبل ما ينادي محرك الدمج.

## السبب الحقيقي

`MainActivity.signingKey()` بيقرأ مفتاح التوقيع من مجلد `assets` بترتيب:

1. `assets/signing-key.pk8` + `assets/signing-cert.der`  (المسار المفضّل)
2. `assets/signing-legacy.p12`  (المسار الاحتياطي)

وفي حزمة 1.69 اللي اتبنت، مجلد `assets` كان فيه بس:

```
assets/base/base.apk
assets/data.json
assets/module.dex
```

يعني **التلات ملفات بتوع التوقيع مش موجودين خالص**، فالقراءة الأولى بترجع `null`،
والقراءة التانية بترمي `FileNotFoundException: signing-legacy.p12` وهو اللي ظهر في الشاشة.

المفتاح نفسه موجود في المشروع (`keystore/zdrat.jks`) لكن ما كانش في `assets`،
فالتطبيق على الموبايل ما كانش شايفه.

## اللي اتعمل في الإصلاح

### 1) توليد ملفات التوقيع ووضعها في `app/src/main/assets/`

| الملف | الحجم | الوظيفة |
|---|---|---|
| `signing-key.pk8` | 1217 بايت | المفتاح الخاص PKCS#8 غير مشفّر (المسار الأساسي) |
| `signing-cert.der` | 778 بايت | شهادة X.509 بصيغة DER (مع المفتاح) |
| `signing-legacy.p12` | 2460 بايت | حاوية PKCS#12 احتياطية، مكتوبة بـ **3DES + SHA-1** عشان أندرويد القديم يفتحها |

الثبات مهم: التلاتة متولّدين من **نفس** `keystore/zdrat.jks`
(alias: `phonebackup`, pass: `phonebackup2026`)، فبصمة الشهادة زي ما هي:

```
SHA-256: A5:50:B1:DF:99:4A:F4:5B:61:79:6A:59:5B:73:A2:64:3A:F6:DC:42:59:CF:EA:54:CE:89:57:2F:68:B0:91:06
SHA-1  : 4E:5A:CC:A4:A5:D8:17:7F:3B:FC:35:AD:AD:17:11:3D:A3:C4:09:FF
CN=ZDRAT, O=Personal, C=EG
```

كلمة سر `signing-legacy.p12` هي نفسها اللي في الكود: `apkmerge-patch-2026`
(`KEYSTORE_PASS` في `MainActivity`).

### 2) تقوية الكود (`MainActivity.java`)

- `signingKey()` بقى بيتحقق من طول كل ملف قبل ما يستخدمه، وبيجرّب المسارين
  (PKCS#8 + DER، وبعده الـ PKCS#12) قبل ما يستسلم.
- بقى بيحفظ المفتاح في `cachedKey` في الحالتين (قبل كده مسار PKCS#8 كان مش بيحفظه).
- لو الحزمة ناقصة مفتاح، بقى بيطلع رسالة عربية واضحة بتقول أنهي ملف ناقص،
  بدل `FileNotFoundException` خام:

```
تعذّر تجهيز مفتاح التوقيع، لذلك لا يمكن إنتاج ملف موقّع.
لا يوجد مفتاح توقيع صالح داخل حزمة التطبيق. المطلوب أحد هذين:
1) signing-key.pk8 + signing-cert.der — موجود: نعم / نعم
2) signing-legacy.p12 — موجود: نعم
```

- اتضاف `catch (SigningUnavailable)` في مسار الدمج، فالفشل بقى يظهر كرسالة مفهومة.

## مهم عند إعادة البناء

المشكلة الأصلية إن مجلد `assets` ما اتنقلش كامل وقت التغليف. لما تبني:

- لازم تنقل **كل** محتويات `app/src/main/assets` جوه الـ APK، مش `module.dex` و `base/` بس.
- سكربتات البناء في المشروع (`build-local.sh` و `build.sh`) بتنقل المجلد كله
  (`cp -r app/src/main/assets assets`) — فلو بنيت بأدوات تانية، اتأكد إن التلات
  ملفات `signing-*` جوه الـ APK، وإلا المشكلة هترجع تاني.

اختبار سريع بعد البناء:

```bash
unzip -l ZDRAT.apk | grep signing
# لازم تشوف:
#   assets/signing-key.pk8
#   assets/signing-cert.der
#   assets/signing-legacy.p12
```

## الملف الجاهز

`ZDRAT-1.69-fixed.apk` — مبني من نفس الكود بعد الإصلاح، موقّع بنفس مفتاح
`keystore/zdrat.jks`، وفيه المفاتيح التلاتة جوه `assets`.
التطبيقات اللي هتتدمج وتتوقّع من التطبيق هتطلع بنفس بصمة الشهادة أعلاه.
