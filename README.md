# LinuxDesk for Android

تطبيق أندرويد متكامل لتشغيل توزيعات لينكس من ملفات ISO على معمارية ARM64 بواجهة عصرية سهلة الاستخدام.

## مكونات المشروع
- `app/src/main/java/com/linuxdesk/app/MainActivity.kt`: الواجهات الكاملة (لوحة التحكم، معالج ISO، شاشة سطح المكتب والشريط العائم).
- `app/src/main/java/com/linuxdesk/app/core/QemuEngineManager.kt`: مدير الأقراص الافتراضية `qcow2` وتشغيل محرك QEMU.
- `app/src/main/java/com/linuxdesk/app/core/LinuxVmService.kt`: خدمة التشغيل في الخلفية المتوافقة مع Android 14+.
- `.github/workflows/build-apk.yml`: خط بناء تلقائي عبر GitHub Actions.

## ترخيص QEMU (GPLv2)
يعتمد محرك المحاكاة في هذا المشروع على **QEMU** المرخص بموجب رخصة **GNU General Public License v2 (GPLv2)**.
