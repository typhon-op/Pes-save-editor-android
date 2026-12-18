package com.typhon.peseditor.i18n

/**
 * Arabic translations for the PES SAVE EDITOR.
 *
 * Technical game terms follow the Arabic PES wording:
 * Master League = الدوري الرئيسي, Become a Legend = كن أسطورة,
 * Transfer Budget = ميزانية الانتقالات, Salary Budget = ميزانية الرواتب,
 * Focus Points = نقاط التركيز, Save = ملف الحفظ, Import = استيراد, Export = تصدير.
 */
internal object Arabic {

    val strings: Map<String, String> = mapOf(
        // Shared / dialogs
        "Could not complete that action" to "تعذر إكمال هذا الإجراء",
        "OK" to "حسناً",
        "CANCEL" to "إلغاء",
        "IMPORT" to "استيراد",
        "OVERWRITE" to "استبدال",
        "RENAME" to "إعادة تسمية",
        "CLOSE" to "إغلاق",
        "GET APK" to "تنزيل APK",
        "RELEASE PAGE" to "صفحة الإصدار",
        "Replace the loaded save?" to "هل تريد استبدال ملف الحفظ المحمّل؟",
        "The loaded save has changes that are not exported. Importing another save discards them." to
            "يحتوي ملف الحفظ المحمّل على تغييرات لم يتم تصديرها. استيراد ملف حفظ آخر سيلغيها.",
        "The file already exists" to "الملف موجود مسبقاً",
        "Check for updates" to "التحقق من التحديثات",
        "No answer from GitHub." to "لا يوجد رد من GitHub.",
        "No connection to GitHub." to "لا يوجد اتصال بـ GitHub.",
        "The GitHub answer was not readable." to "تعذرت قراءة رد GitHub.",
        "The release has no RELEASE.json metadata. Open the release page." to "لا يحتوي الإصدار على بيانات RELEASE.json. افتح صفحة الإصدار.",
        "The release metadata is unreadable. Open the release page." to "تعذرت قراءة بيانات الإصدار. افتح صفحة الإصدار.",
        "The release metadata has no version code. Open the release page." to "لا تحتوي بيانات الإصدار على رقم إصدار. افتح صفحة الإصدار.",
        "The release metadata names no APK file." to "لا تحدد بيانات الإصدار ملف APK.",
        "The release metadata has no valid SHA-256." to "لا تحتوي بيانات الإصدار على SHA-256 صالح.",
        "The release metadata has no valid file size." to "لا تحتوي بيانات الإصدار على حجم ملف صالح.",
        "The release has no APK asset that matches the metadata." to "لا يحتوي الإصدار على ملف APK مطابق للبيانات.",
        "The release has no verified file size." to "لا يحتوي الإصدار على حجم ملف موثّق.",
        "The release has no verified SHA-256." to "لا يحتوي الإصدار على SHA-256 موثّق.",
        "The downloaded file is incomplete or has the wrong size." to "الملف المنزّل غير مكتمل أو حجمه غير صحيح.",
        "The downloaded file does not match the release hash." to "الملف المنزّل لا يطابق بصمة الإصدار.",
        "update available" to "يتوفر تحديث",

        // Header / navigation
        "Open the project on GitHub" to "فتح المشروع على GitHub",
        "Import folder" to "استيراد المجلد",
        "Import save" to "استيراد ملف حفظ",
        "Export folder" to "تصدير المجلد",
        "Export save" to "تصدير ملف حفظ",
        "THEME" to "السمة",
        "CHECKING…" to "جارٍ التحقق…",
        "CHECK FOR UPDATES" to "التحقق من التحديثات",
        "AWAITING CLUB SAVE" to "بانتظار ملف حفظ النادي",
        "SAVE LOADED" to "تم تحميل ملف الحفظ",
        "EDITS PENDING" to "تغييرات معلّقة",
        "PES 2017" to "PES 2017",
        "PES 2018" to "PES 2018",
        "PES 2013" to "PES 2013",
        "XBOX 360 EUROPE" to "Xbox 360 أوروبا",
        "ANDROID NATIVE PORT" to "نسخة Android الأصلية",

        // Kickoff / status banners
        "Kickoff" to "بداية المباراة",
        "Change are in memory. Export to write the file." to "التغييرات في الذاكرة. صدّر لكتابة الملف.",
        "Changes are in memory. Export to write the file." to "التغييرات في الذاكرة. صدّر لكتابة الملف.",
        "Edit a value, then press SAVE CHANGES." to "عدّل قيمة ثم اضغط حفظ التغييرات.",
        "The editable block was not recognised in this save." to "لم يتم التعرف على الكتلة القابلة للتعديل في ملف الحفظ هذا.",
        "Save changes" to "حفظ التغييرات",
        "Revert all" to "استرجاع الكل",

        // Transfer budget
        "Transfer budget" to "ميزانية الانتقالات",
        "Your signing funds" to "أموالك للتعاقدات",
        "Enter the transfer budget you want in the game." to "استخدم الأزرار لتحديد ميزانية الانتقالات التي تريدها في اللعبة.",
        "Game display" to "عرض اللعبة",
        "New transfer budget" to "ميزانية الانتقالات الجديدة",
        "Apply Transfer Budget" to "تطبيق ميزانية الانتقالات",
        "Reset draft" to "إعادة تعيين المسودة",
        "Undo" to "تراجع",
        "Revert" to "استرجاع",
        "cannot be shown exactly" to "لا يمكن عرضه بدقة",
        "Original" to "الأصلي",
        "Draft" to "المسودة",
        "Applied" to "المطبق",
        "Quick-fill the transfer draft" to "تعبئة سريعة لمسودة الانتقالات",
        "MAX" to "الأقصى",
        "Max" to "الأقصى",

        // Salary budget
        "Salary budget" to "ميزانية الرواتب",
        "Your wage budget" to "ميزانية أجورك",
        "Set your target salary budget. Enter the salary the game shows now and the salary you want; Typhon works out the rest." to
            "حدد ميزانية الرواتب المستهدفة. أدخل الراتب الذي تعرضه اللعبة الآن والراتب الذي تريده، ويحسب Typhon الباقي.",
        "Salary cap · game display" to "سقف الرواتب · عرض اللعبة",
        "Current Salary Budget shown in Master League" to "ميزانية الرواتب الحالية المعروضة في الدوري الرئيسي",
        "New salary budget" to "ميزانية الرواتب الجديدة",
        "Quick-fill the new salary budget" to "تعبئة سريعة لميزانية الرواتب الجديدة",
        "Enter the current in-game value to see the wage bill." to "أدخل القيمة الحالية في اللعبة لرؤية إجمالي الأجور.",
        "Apply Salary Budget" to "تطبيق ميزانية الرواتب",
        "Reset drafts" to "إعادة تعيين المسودات",
        "The salary budget of PES 2017 was not located in the supplied saves, so the editor does not write it. A wrong salary cap would show a wrong value in the game. Transfer budget and focus points stay editable." to
            "لم يتم العثور على ميزانية الرواتب في ملفات حفظ PES 2017 المقدمة، لذلك لا يكتبها المحرر. سقف رواتب خاطئ سيظهر كقيمة خاطئة في اللعبة. تبقى ميزانية الانتقالات ونقاط التركيز قابلة للتعديل.",
        "The salary budget of PES 2018 was not located in the supplied saves, so the editor does not write it. A wrong salary cap would show a wrong value in the game. Transfer budget and focus points stay editable." to
            "لم يتم العثور على ميزانية الرواتب في ملفات حفظ PES 2018 المقدمة، لذلك لا يكتبها المحرر. سقف رواتب خاطئ سيظهر كقيمة خاطئة في اللعبة. تبقى ميزانية الانتقالات ونقاط التركيز قابلة للتعديل.",

        // Become a Legend focus points
        "Become a Legend focus points" to "نقاط التركيز في كن أسطورة",
        "Points left to spend" to "النقاط المتبقية للإنفاق",
        "Set the focus points you want to have left to spend. The training areas and the rest of the player stay as they are." to
            "حدد نقاط التركيز التي تريد أن تتبقى للإنفاق. تبقى مناطق التدريب وباقي اللاعب كما هي.",
        "Focus points" to "نقاط التركيز",
        "New focus points" to "نقاط التركيز الجديدة",
        "Apply Focus Points" to "تطبيق نقاط التركيز",
        "The focus points block was not recognised in this save." to "لم يتم التعرف على كتلة نقاط التركيز في ملف الحفظ هذا.",
        "Select a Become a Legend career first." to "اختر مسيرة في كن أسطورة أولاً.",
        "Select a Master League career first." to "اختر مسيرة في الدوري الرئيسي أولاً.",
        "Enter a different focus points value before you apply." to "أدخل قيمة مختلفة لنقاط التركيز قبل التطبيق.",
        "The focus points block was not recognised in this save, so nothing can be written." to
            "لم يتم التعرف على كتلة نقاط التركيز في ملف الحفظ هذا، لذلك لا يمكن كتابة أي شيء.",
        "The focus points block was not recognised, so nothing was written." to
            "لم يتم التعرف على كتلة نقاط التركيز، لذلك لم يُكتب أي شيء.",
        "The edited focus points did not read back. Nothing was changed." to
            "لم تتم قراءة نقاط التركيز المعدلة مرة أخرى. لم يتغير شيء.",
        "Session storage is not available. Nothing was applied." to "تخزين الجلسة غير متاح. لم يتم تطبيق شيء.",
        "Nothing to undo for the focus points." to "لا يوجد شيء للتراجع عنه في نقاط التركيز.",
        "The focus points already hold their imported value." to "نقاط التركيز تحمل بالفعل قيمتها المستوردة.",
        "The focus points were not applied: The session could not be stored. Nothing was changed." to
            "لم يتم تطبيق نقاط التركيز: تعذر تخزين الجلسة. لم يتغير شيء.",
        "A newer action replaced this change. Nothing was applied." to "إجراء أحدث استبدل هذا التغيير. لم يتم تطبيق شيء.",
        "The change was cancelled before it was committed. Nothing was applied." to "تم إلغاء التغيير قبل حفظه. لم يتم تطبيق شيء.",

        // Stored files
        "Stored files" to "الملفات المخزنة",
        "Private copies kept by the editor" to "نسخ خاصة يحتفظ بها المحرر",
        "The editor keeps an original copy of each imported save, and the working session. Cleanup removes the old copies. The active save and the newest copy are always kept." to
            "يحتفظ المحرر بنسخة أصلية من كل ملف حفظ مستورد، وبجلسة العمل. التنظيف يزيل النسخ القديمة. تبقى ملفات الحفظ النشطة وأحدث نسخة دائماً.",
        "No stored files yet." to "لا توجد ملفات مخزنة بعد.",
        "Free up space" to "تحرير مساحة",
        "Cleaned up of stored files." to "تم تنظيف الملفات المخزنة.",
        "Nothing to clean up. The active save and the newest copy are kept." to
            "لا يوجد ما يمكن تنظيفه. تبقى ملفات الحفظ النشطة وأحدث نسخة.",

        // Export card
        "Export completed successfully" to "اكتمل التصدير بنجاح",
        "ZIP file ready" to "ملف ZIP جاهز",
        "Share" to "مشاركة",
        "Open" to "فتح",
        "Hide" to "إخفاء",
        "Your choice is saved for this game and used next time." to "يتم حفظ اختيارك لهذه اللعبة واستخدامه في المرة القادمة.",
        "Currency" to "العملة",
        "Unknown currency" to "عملة غير معروفة",
        "Euro" to "يورو",
        "US Dollar" to "دولار أمريكي",
        "British Pound" to "جنيه إسترليني",
        "Brazilian Real" to "ريال برازيلي",
        "Japanese Yen" to "ين ياباني",
        "Your saved choice for this game" to "اختيارك المحفوظ لهذه اللعبة",
        "Your saved choice for PES 2013" to "اختيارك المحفوظ لـ PES 2013",
        "Default for this game" to "الافتراضي لهذه اللعبة",
        "Detected from the save" to "تم اكتشافها من ملف الحفظ",
        "selected by you" to "اخترتها أنت",
        "default" to "افتراضي",
        "Default" to "افتراضي",

        // Theme panel
        "Colour theme" to "سمة الألوان",
        "Tap a theme to preview it" to "اضغط على سمة لمعاينتها",
        "Pitch Emerald is the default. Your choice is saved and used next time." to
            "Pitch Emerald هي الافتراضية. يتم حفظ اختيارك واستخدامه في المرة القادمة.",
        "Pitch Emerald" to "Pitch Emerald",
        "Champions Night" to "Champions Night",
        "Derby Crimson" to "Derby Crimson",
        "World Cup Night" to "World Cup Night",
        "Stadium Lights" to "Stadium Lights",
        "Legendary Gold" to "Legendary Gold",

        // Career manager
        "Career manager" to "إدارة المسيرة",
        "ALL ML" to "كل الدوري الرئيسي",
        "ALL BAL" to "كل كن أسطورة",
        "ALL" to "الكل",
        "CLEAR SELECTION" to "مسح التحديد",
        "Select all Master League careers" to "تحديد كل مسيرات الدوري الرئيسي",
        "Select all Become a Legend careers" to "تحديد كل مسيرات كن أسطورة",
        "Select all careers" to "تحديد كل المسيرات",
        "Clear career selection" to "مسح تحديد المسيرات",
        "Select a Master League career" to "اختر مسيرة في الدوري الرئيسي",
        "Select a Become a Legend career" to "اختر مسيرة في كن أسطورة",
        "Master League" to "الدوري الرئيسي",
        "Become a Legend" to "كن أسطورة",
        "Applied · Draft pending" to "مطبق · مسودة معلّقة",
        "Applied · Error" to "مطبق · خطأ",
        "Draft pending · Error" to "مسودة معلّقة · خطأ",
        "Applied · Draft pending · Error" to "مطبق · مسودة معلّقة · خطأ",
        "Draft pending" to "مسودة معلّقة",
        "Error" to "خطأ",
        "Selected" to "محدد",
        "Not selected" to "غير محدد",
        "EDITING" to "جارٍ التعديل",
        "EDIT" to "تعديل",
        "UNDO DRAFT" to "تراجع عن المسودة",
        "REVERT CAREER" to "استرجاع المسيرة",
        "UNDO LAST" to "تراجع عن الأخير",
        "PENDING CHANGES IN THE SELECTED CAREERS" to "التغييرات المعلّقة في المسيرات المحددة",
        "No career is selected. Tick at least one career to apply changes." to
            "لم يتم تحديد أي مسيرة. حدد مسيرة واحدة على الأقل لتطبيق التغييرات.",
        "No pending changes. Edit a value, then press SAVE CHANGES." to
            "لا توجد تغييرات معلّقة. عدّل قيمة ثم اضغط حفظ التغييرات.",
        "Review the list, then press SAVE CHANGES to apply every selected career in one batch. If any career fails, none of them is applied." to
            "راجع القائمة ثم اضغط حفظ التغييرات لتطبيق كل مسيرة محددة في دفعة واحدة. إذا فشلت أي مسيرة، لا يتم تطبيق أي منها.",
        "Tick the careers to change, edit the active career, then press SAVE CHANGES. Unselected careers stay byte-identical in the export." to
            "حدد المسيرات التي تريد تغييرها، وعدّل المسيرة النشطة، ثم اضغط حفظ التغييرات. تبقى المسيرات غير المحددة مطابقة تماماً في التصدير.",
        "Stored files are not shown here." to "لا تُعرض الملفات المخزنة هنا.",

        // Import / save / currency state messages
        "The import was cancelled. Nothing was changed." to "تم إلغاء الاستيراد. لم يتغير شيء.",
        "Import failed" to "فشل الاستيراد",
        "Session storage is not available. Nothing was imported." to "تخزين الجلسة غير متاح. لم يتم استيراد شيء.",
        "A newer action replaced this import. Nothing was changed." to "إجراء أحدث استبدل هذا الاستيراد. لم يتغير شيء.",
        "The import was cancelled. Nothing was changed. " to "تم إلغاء الاستيراد. لم يتغير شيء.",
        "The save was cancelled before it was committed. Nothing was saved." to "تم إلغاء الحفظ قبل تنفيذه. لم يتم حفظ شيء.",
        "A newer action replaced this save. Nothing was saved." to "إجراء أحدث استبدل هذا الحفظ. لم يتم حفظ شيء.",
        "Select at least one career before you save." to "حدد مسيرة واحدة على الأقل قبل الحفظ.",
        "Enter a different value in at least one selected career before you save." to
            "أدخل قيمة مختلفة في مسيرة محددة واحدة على الأقل قبل الحفظ.",
        "Session storage is not available. Nothing was saved." to "تخزين الجلسة غير متاح. لم يتم حفظ شيء.",
        "Import a save before you export." to "استورد ملف حفظ قبل التصدير.",
        "Export stage 'building save' failed: press SAVE CHANGES before you export." to
            "فشلت مرحلة 'بناء ملف الحفظ': اضغط حفظ التغييرات قبل التصدير.",
        "Export stage 'building save' failed: the imported save is no longer in memory. Import it again." to
            "فشلت مرحلة 'بناء ملف الحفظ': ملف الحفظ المستورد لم يعد في الذاكرة. استورده مرة أخرى.",
        "Export stage 'building save' failed: the stored original is missing. Import the save again." to
            "فشلت مرحلة 'بناء ملف الحفظ': النسخة الأصلية المخزنة مفقودة. استورد ملف الحفظ مرة أخرى.",
        "A newer action replaced this export. Nothing was exported." to "إجراء أحدث استبدل هذا التصدير. لم يتم تصدير شيء.",
        "The export was cancelled before the file was published." to "تم إلغاء التصدير قبل نشر الملف.",
        "ZIP file saved and verified." to "تم حفظ ملف ZIP والتحقق منه.",
        "The export was lost. Press EXPORT SAVE again." to "فُقد التصدير. اضغط تصدير ملف حفظ مرة أخرى.",
        "The export was cancelled. No file was written." to "تم إلغاء التصدير. لم يُكتب أي ملف.",
        "The system save dialog returned a name that already exists. Try a new name." to
            "أعاد مربع الحفظ اسم ملف موجود مسبقاً. جرّب اسماً جديداً.",
        "The export could not be written: the provider refused it" to "تعذر كتابة التصدير: رفضه مزود التخزين",
        "Currency set to Euro (€). The stored value is unchanged." to "تم تعيين العملة إلى يورو (€). القيمة المخزنة دون تغيير.",
        "Drafts dropped. Applied changes stay in memory." to "تم إسقاط المسودات. تبقى التغييرات المطبقة في الذاكرة.",
        "Reverting" to "جارٍ الاسترجاع",
        "Restoring session" to "جارٍ استعادة الجلسة",
        "Preparing the save..." to "جارٍ تحضير ملف الحفظ...",
        "Building save..." to "جارٍ بناء ملف الحفظ...",
        "Verifying save..." to "جارٍ التحقق من ملف الحفظ...",
        "Creating ZIP archive..." to "جارٍ إنشاء أرشيف ZIP...",
        "Importing save..." to "جارٍ استيراد ملف الحفظ...",
        "Applying budget" to "جارٍ تطبيق الميزانية",
        "Applying focus points" to "جارٍ تطبيق نقاط التركيز",
        "Undoing" to "جارٍ التراجع",
        "Saving..." to "جارٍ الحفظ...",
        "Reverted to the values in the save" to "تمت الاستعادة إلى القيم الموجودة في ملف الحفظ",
        "The last session was damaged. The previous committed session was restored." to
            "تلفت الجلسة الأخيرة. تمت استعادة الجلسة المحفوظة السابقة.",
        "The interrupted session could not be restored." to "تعذرت استعادة الجلسة المتوقفة.",
        "The session restore was cancelled." to "تم إلغاء استعادة الجلسة.",
        "The interrupted session holds none of its careers any more." to "لم تعد الجلسة المتوقفة تحتوي على أي من مسيراتها.",
        "The interrupted session holds neither save any more." to "لم تعد الجلسة المتوقفة تحتوي على أي من ملفي الحفظ.",
        "The stored files could not be cleaned up: The storage failed" to "تعذر تنظيف الملفات المخزنة: فشل التخزين",
        "Nothing to clean up." to "لا يوجد ما يمكن تنظيفه.",

        // Transfer / salary validation messages
        "The budget block in this save was not recognised, so nothing can be written." to
            "لم يتم التعرف على كتلة الميزانية في ملف الحفظ هذا، لذلك لا يمكن كتابة أي شيء.",
        "The budget block was not recognised, so nothing was written." to
            "لم يتم التعرف على كتلة الميزانية، لذلك لم يُكتب أي شيء.",
        "The edited values did not read back. Nothing was changed." to
            "لم تتم قراءة القيم المعدلة مرة أخرى. لم يتغير شيء.",
        "The edited Transfer Budget did not read back. Nothing was changed." to
            "لم تتم قراءة ميزانية الانتقالات المعدلة مرة أخرى. لم يتغير شيء.",
        "The edited Salary Budget did not read back. Nothing was changed." to
            "لم تتم قراءة ميزانية الرواتب المعدلة مرة أخرى. لم يتغير شيء.",
        "Enter a different Transfer Budget before you apply." to "أدخل ميزانية انتقالات مختلفة قبل التطبيق.",
        "Enter a different Salary Budget before you apply." to "أدخل ميزانية رواتب مختلفة قبل التطبيق.",
        "Nothing to undo for the Transfer Budget." to "لا يوجد شيء للتراجع عنه في ميزانية الانتقالات.",
        "Nothing to undo for the Salary Budget." to "لا يوجد شيء للتراجع عنه في ميزانية الرواتب.",
        "The Transfer Budget already holds its imported value." to "ميزانية الانتقالات تحمل بالفعل قيمتها المستوردة.",
        "The Salary Budget already holds its imported value." to "ميزانية الرواتب تحمل بالفعل قيمتها المستوردة.",
        "The budget was not applied: The session could not be stored. Nothing was changed." to
            "لم يتم تطبيق الميزانية: تعذر تخزين الجلسة. لم يتغير شيء.",

        // PES 2013
        "PES 2013 Android folder" to "مجلد PES 2013 لنظام Android",
        "Use Import folder and Export folder above. Typhon works on a copy and never overwrites your original files. The exported folder must be copied back to Documents/KONAMI so the game finds it." to
            "استخدم استيراد المجلد وتصدير المجلد في الأعلى. يعمل Typhon على نسخة ولا يستبدل ملفاتك الأصلية أبداً. يجب نسخ المجلد المصدَّر إلى Documents/KONAMI ليجده اللعبة.",
        "Ready for kickoff — import your KONAMI save folder to start." to
            "جاهز للبدء — استورد مجلد حفظ KONAMI للبداية.",
        "PES 2013 currency" to "عملة PES 2013",
        "Euro reference · PES 2013 rules only" to "المرجع باليورو · قواعد PES 2013 فقط",
        "Your choice is saved for PES 2013 and used next time." to "يتم حفظ اختيارك لـ PES 2013 واستخدامه في المرة القادمة.",
        "Files" to "الملفات",
        "Kept" to "محفوظ",
        " (Euro value)" to " (قيمة باليورو)",
        "Import a KONAMI folder that holds ML01.bin or ML02.bin, then select the career in the Career Manager." to
            "استورد مجلد KONAMI الذي يحتوي على ML01.bin أو ML02.bin، ثم اختر المسيرة في إدارة المسيرة.",
        "Import a KONAMI folder that holds BL01.bin or BL02.bin, then select the career in the Career Manager." to
            "استورد مجلد KONAMI الذي يحتوي على BL01.bin أو BL02.bin، ثم اختر المسيرة في إدارة المسيرة.",
        "CLUB VALUE" to "قيمة النادي",
        "The club value is not readable in this save, so it is not offered." to
            "قيمة النادي غير قابلة للقراءة في ملف الحفظ هذا، لذلك لا تُعرض.",
        "Use the buttons to change the club value." to "استخدم الأزرار لتغيير قيمة النادي.",
        "Unknown currency: the club value is the Euro value." to "عملة غير معروفة: قيمة النادي هي قيمة اليورو.",
        "APPLY CLUB VALUE" to "تطبيق قيمة النادي",
        "UNDO CLUB" to "تراجع عن النادي",
        "REVERT CLUB" to "استرجاع النادي",
        "Set the player's values. Range 1 to 99." to "حدد قيم اللاعب. النطاق من 1 إلى 99.",
        "APPLY PLAYER VALUES" to "تطبيق قيم اللاعب",
        "UNDO PLAYER" to "تراجع عن اللاعب",
        "REVERT PLAYER" to "استرجاع اللاعب",
        "GP POINTS" to "نقاط GP",
        "APPLY GP" to "تطبيق GP",
        "UNDO GP" to "تراجع عن GP",
        "REVERT GP" to "استرجاع GP",
        "Unchanged." to "دون تغيير.",
        "Draft matches the working copy. Not modified." to "المسودة تطابق نسخة العمل. لم يتم التعديل.",
        "Export verified" to "تم التحقق من التصدير",
        "Export result" to "نتيجة التصدير",
        "passed" to "ناجح",
        "Drafts are not applied. Press SAVE CHANGES." to "المسودات غير مطبقة. اضغط حفظ التغييرات.",
        "Changes are in the working copy. Export the folder to write them." to
            "التغييرات في نسخة العمل. صدّر المجلد لكتابتها.",
        "Folder selection was cancelled. Nothing was changed." to "تم إلغاء اختيار المجلد. لم يتغير شيء.",
        "Another action is running. Nothing was imported." to "هناك إجراء آخر قيد التشغيل. لم يتم استيراد شيء.",
        "Import a PES 2013 folder first." to "استورد مجلد PES 2013 أولاً.",
        "Session storage is not available. Nothing was changed." to "تخزين الجلسة غير متاح. لم يتغير شيء.",
        "Select at least one career before you save." to "حدد مسيرة واحدة على الأقل قبل الحفظ.",
        "The action was cancelled. Nothing was changed." to "تم إلغاء الإجراء. لم يتغير شيء.",
        "The action failed." to "فشل الإجراء.",
        "The save was not applied." to "لم يتم تطبيق الحفظ.",
        "No value changed." to "لم تتغير أي قيمة.",
        "Nothing to undo." to "لا يوجد شيء للتراجع عنه.",
        "Nothing to undo for that career." to "لا يوجد شيء للتراجع عنه لهذه المسيرة.",
        "Drafts dropped for that career. Applied changes stay in memory." to
            "تم إسقاط مسودات هذه المسيرة. تبقى التغييرات المطبقة في الذاكرة.",
        "Reverted that career to the values in the save." to "تمت استعادة هذه المسيرة إلى القيم الموجودة في ملف الحفظ.",
        "Every edit was dropped. The imported folder is unchanged." to "تم إسقاط كل التعديلات. المجلد المستورد دون تغيير.",
        "Press SAVE CHANGES before exporting, so every draft is applied." to
            "اضغط حفظ التغييرات قبل التصدير، ليتم تطبيق كل مسودة.",

        // PES 2013 player ability names
        "Body balance" to "توازن الجسم",
        "Top speed" to "أقصى سرعة",
        "Responsiveness" to "الاستجابة",
        "Explosive power" to "القوة الانفجارية",
        "Dribble accuracy" to "دقة المراوغة",
        "Dribble speed" to "سرعة المراوغة",
        "Short pass accuracy" to "دقة التمرير القصير",
        "Short pass speed" to "سرعة التمرير القصير",
        "Long pass accuracy" to "دقة التمرير الطويل",
        "Long pass speed" to "سرعة التمرير الطويل",
        "Shot accuracy" to "دقة التسديد",
        "Shot power" to "قوة التسديد",
        "Place kicking" to "الركلات الموجهة",
        "Swerve" to "الانحناء",
        "Teamwork" to "روح الفريق",
        "Ball control" to "التحكم بالكرة",
        "Goalkeeping" to "حراسة المرمى",
        "Attack" to "الهجوم",
        "Defence" to "الدفاع",
        "Balance" to "التوازن",
        "Stamina" to "التحمل",
        "Speed" to "السرعة",
        "Acceleration" to "التسارع",
        "Response" to "الاستجابة",
        "Agility" to "الرشاقة",
        "Dribble Accuracy" to "دقة المراوغة",
        "Dribble Speed" to "سرعة المراوغة",
        "Short Pass Accuracy" to "دقة التمرير القصير",
        "Short Pass Speed" to "سرعة التمرير القصير",
        "Long Pass Accuracy" to "دقة التمرير الطويل",
        "Long Pass Speed" to "سرعة التمرير الطويل",
        "Shot Accuracy" to "دقة التسديد",
        "Shot Power" to "قوة التسديد",
        "Shot Technique" to "أسلوب التسديد",
        "Free Kick Accuracy" to "دقة الركلات الحرة",
        "Curling" to "الانحناء",
        "Header" to "الرأسيات",
        "Jump" to "القفز",
        "Technique" to "المهارة",
        "Aggression" to "العدوانية",
        "Mentality" to "العقلية",
        "Goalkeeper Skill" to "مهارة حارس المرمى",
        "Team Work" to "روح الفريق",
        "Tenacity" to "الإصرار",
        "Weak Foot Accuracy" to "دقة القدم الأضعف",
        "Weak Foot Frequency" to "تكرار القدم الأضعف",
        "Consistency" to "الثبات",
        "Injury Tolerance" to "تحمل الإصابات",
        "Form" to "اللياقة",
        "Condition" to "الحالة",
        "Dribbling" to "المراوغة",
        "Passing" to "التمرير",
        "Shooting" to "التسديد",
        "Heading" to "الرأسيات",
        "Tackling" to "الاعتراض",
        "Goalkeeping" to "حراسة المرمى",
        "Physical" to "البدنية",
        "Defensive" to "الدفاعية",
        "Attacking" to "الهجومية",
        "Top Speed" to "أقصى سرعة",
        "LANGUAGE" to "اللغة",
        "Language" to "اللغة",
        "Choose the language of the app" to "اختر لغة التطبيق",
        "Your language choice is saved and used next time." to "يُحفظ اختيارك للغة ويُستخدم في المرة القادمة.",
        "SELECTED" to "محدد",
        "-" to "-",
        "88:88" to "88:88",
        "ARCADE" to "أركيد",
        "CONTROL ROOM" to "غرفة التحكم",
        "CR" to "CR",
        "DECK" to "البطاقات",
        "HOME" to "الرئيسية",
        "INSERT SAVE" to "أدخل ملف الحفظ",
        "Import your KONAMI folder to start. The caddy keeps your originals untouched." to "استورد مجلد KONAMI للبدء. يحافظ الحامل على ملفاتك الأصلية دون تغيير.",
        "MATCHDAY" to "يوم المباراة",
        "NEXT ▶" to "التالي ▶",
        "No pending drafts. Edit a value on step 3 first." to "لا توجد مسودات معلقة. عدّل قيمة في الخطوة 3 أولاً.",
        "PES//EDIT" to "PES//EDIT",
        "REVIEW BEFORE SAVING" to "راجع قبل الحفظ",
        "SPECIAL\nEDITION" to "إصدار\nخاص",
        "SPLIT CONSOLE" to "وحدة تحكم منقسمة",
        "THE FIVE STEP CADDY" to "حامل الخطوات الخمس",
        "THE SAVE ALMANAC" to "تقويم ملفات الحفظ",
        "TYPHON://SAVE_EDITOR" to "TYPHON://SAVE_EDITOR",
        "[github]" to "[github]",
        "i" to "i",
        "• \$row" to "• \$row",
        "◀ PREV" to "◀ السابق",
    )

    val patterns: List<Pair<Regex, String>> = listOf(
        // Dynamic labels and counters
        Regex("^Last imported: (.*?) from (.*)$") to "آخر استيراد: $1 من $2",
        Regex("^Last imported: (.*)$") to "آخر استيراد: $1",
        Regex("^Last export destination: (.*)$") to "آخر وجهة تصدير: $1",
        Regex("^Largest (.*?) · steps of (.*)$") to "الأقصى $1 · الخطوات $2",
        Regex("^Not offered for (.*)$") to "غير متاح لـ $1",
        Regex("^Currency: (.*)$") to "العملة: $1",
        Regex("^Wage bill implied: (.*)$") to "إجمالي الأجور المستنتج: $1",
        Regex("^Valid range 0 to (.*?)\\. Spent in the seven training areas: (.*?)\\.$") to
            "النطاق الصالح من 0 إلى $1. المنفق في مناطق التدريب السبع: $2.",
        Regex("^Import a (.*?) Become a Legend save to edit focus points\\.$") to
            "استورد ملف حفظ كن أسطورة لـ $1 لتعديل نقاط التركيز.",
        Regex("^File: (.*)$") to "الملف: $1",
        Regex("^Location: (.*)$") to "الموقع: $1",
        Regex("^Size: (.*)$") to "الحجم: $1",
        Regex("^SHA-256: (.*)$") to "SHA-256: $1",
        Regex("^Folder SHA-256: (.*)$") to "بصمة المجلد SHA-256: $1",
        Regex("^(\\d+) original\\(s\\) · (.*) used$") to "$1 نسخة أصلية · $2 مستخدم",
        Regex("^(\\d+) active career\\(s\\) · (\\d+) selected$") to "$1 مسيرة نشطة · $2 محددة",
        Regex("^(\\d+) file\\(s\\), structure kept$") to "$1 ملف، الهيكل محفوظ",
        Regex("^(\\d+) bytes$") to "$1 بايت",
        Regex("^(\\d+) ability draft\\(s\\)$") to "$1 مسودة قدرة",
        Regex("^Pending: (.*)$") to "معلّق: $1",
        Regex("^Select (.*), slot (.*)$") to "تحديد $1، الفتحة $2",
        Regex("^Select (.*)$") to "تحديد $1",
        Regex("^Career status: (.*)$") to "حالة المسيرة: $1",
        Regex("^Edit (.*)$") to "تعديل $1",
        Regex("^Master League(.*)$") to "الدوري الرئيسي$1",
        Regex("^Become a Legend(.*)$") to "كن أسطورة$1",
        Regex("^PES 2017 · XBOX 360 EUROPE$") to "PES 2017 · Xbox 360 أوروبا",
        Regex("^PES 2018 · XBOX 360 EUROPE$") to "PES 2018 · Xbox 360 أوروبا",
        Regex("^PES 2013 · ANDROID NATIVE PORT$") to "PES 2013 · نسخة Android الأصلية",
        Regex("^PES 2013 · Android native port$") to "PES 2013 · نسخة Android الأصلية",
        Regex("^(PES 20(?:13|17|18)) · Xbox 360 Europe$") to "$1 · Xbox 360 أوروبا",
        Regex("^Ready for kickoff — import a (.*?) save to unlock club finances\\.$") to
            "جاهز للبدء — استورد ملف حفظ $1 لفتح مالية النادي.",
        Regex("^(.*?) \\(Euro value\\)$") to "$1 (قيمة باليورو)",
        Regex("^Loaded: (.*)$") to "تم التحميل: $1",

        // PES 2013 dynamic messages
        Regex("^(.*?) of the Euro value · (.*)$") to "$1 من قيمة اليورو · $2",
        Regex("^Unknown currency · (.*)$") to "عملة غير معروفة · $1",
        Regex("^In the game: (.*)$") to "في اللعبة: $1",
        Regex("^New club value \\((.*)\\)$") to "قيمة النادي الجديدة ($1)",
        Regex("^Original GP: (.*?) · Current GP: (.*)$") to "GP الأصلي: $1 · GP الحالي: $2",
        Regex("^New GP \\(0 to (.*)\\)$") to "GP الجديد (من 0 إلى $1)",
        Regex("^Modified in the working copy: (.*?) \\(original (.*?)\\)\\.$") to
            "معدّل في نسخة العمل: $1 (الأصلي $2).",
        Regex("^Invalid GP: enter a whole number from 0 to (.*)\\.$") to
            "GP غير صالح: أدخل عدداً صحيحاً من 0 إلى $1.",
        Regex("^Modified: (.*?) → (.*?) \\(not applied yet\\)\\.$") to
            "معدّل: $1 → $2 (لم يُطبّق بعد).",
        Regex("^Files: (.*?) · changed: (.*?) · bytes: (.*)$") to "الملفات: $1 · المتغيرة: $2 · البايتات: $3",
        Regex("^Destination: (.*)$") to "الوجهة: $1",
        Regex("^Re-import check: (.*)$") to "فحص إعادة الاستيراد: $1",
        Regex("^Backup: (\\d+) file\\(s\\), (.*?) MB, id (.*)$") to "نسخة احتياطية: $1 ملف، $2 ميغابايت، المعرّف $3",

        // Career / state banners
        Regex("^(.+) loaded: (\\d+) career\\(s\\) · (\\d+) Master League, (\\d+) Become a Legend$") to
            "تم تحميل $1: $2 مسيرة · $3 الدوري الرئيسي، $4 كن أسطورة",
        Regex("^Changes applied in memory for (\\d+) career\\(s\\) · press EXPORT SAVE(.*)$") to
            "تم تطبيق التغييرات في الذاكرة لـ $1 مسيرة · اضغط تصدير ملف حفظ$2",
        Regex("^Transfer Budget applied for (.*?) · press EXPORT SAVE$") to
            "تم تطبيق ميزانية الانتقالات لـ $1 · اضغط تصدير ملف حفظ",
        Regex("^Salary Budget applied for (.*?) · press EXPORT SAVE$") to
            "تم تطبيق ميزانية الرواتب لـ $1 · اضغط تصدير ملف حفظ",
        Regex("^Focus points applied for (.*?) · press EXPORT SAVE$") to
            "تم تطبيق نقاط التركيز لـ $1 · اضغط تصدير ملف حفظ",
        Regex("^Transfer Budget undone for (.*)$") to "تم التراجع عن ميزانية الانتقالات لـ $1",
        Regex("^Salary Budget undone for (.*)$") to "تم التراجع عن ميزانية الرواتب لـ $1",
        Regex("^Focus points undone for (.*)$") to "تم التراجع عن نقاط التركيز لـ $1",
        Regex("^Transfer Budget restored to its imported value for (.*)$") to
            "تمت استعادة ميزانية الانتقالات لقيمتها المستوردة لـ $1",
        Regex("^Salary Budget restored to its imported value for (.*)$") to
            "تمت استعادة ميزانية الرواتب لقيمتها المستوردة لـ $1",
        Regex("^Focus points restored to their imported value for (.*)$") to
            "تمت استعادة نقاط التركيز لقيمتها المستوردة لـ $1",
        Regex("^Currency set to (.*?)\\. The stored values are unchanged\\.$") to
            "تم تعيين العملة إلى $1. القيم المخزنة دون تغيير.",
        Regex("^Currency set to (.*?)\\. A save value cannot be shown exactly in that currency; enter a value the game can show\\. The stored value is unchanged\\.$") to
            "تم تعيين العملة إلى $1. لا يمكن عرض قيمة محفوظة بدقة في هذه العملة؛ أدخل قيمة يمكن للعبة عرضها. القيمة المخزنة دون تغيير.",
        Regex("^The salary budget of (.*?) was not located in the supplied saves, so the editor does not write it\\. A wrong salary cap would show a wrong value in the game\\. Transfer budget and focus points stay editable\\.$") to
            "لم يتم العثور على ميزانية الرواتب في ملفات حفظ $1 المقدمة، لذلك لا يكتبها المحرر. سقف رواتب خاطئ سيظهر كقيمة خاطئة في اللعبة. تبقى ميزانية الانتقالات ونقاط التركيز قابلة للتعديل.",
        Regex("^Needed: one more (.*?) save from the same career with the same squad and a salary budget the game shows, or a save where only the board's salary cap changed\\.$") to
            "المطلوب: ملف حفظ آخر لـ $1 من المسيرة نفسها بالتشكيلة نفسها مع ميزانية رواتب تعرضها اللعبة، أو ملف حفظ تغيّر فيه سقف رواتب الإدارة فقط.",
        Regex("^Session restored for (\\d+) career\\(s\\)\\. Press EXPORT SAVE to continue\\.$") to
            "تمت استعادة الجلسة لـ $1 مسيرة. اضغط تصدير ملف حفظ للمتابعة.",
        Regex("^Session restored for (\\d+) career\\(s\\)\\. Drafts are kept apart from applied changes\\.$") to
            "تمت استعادة الجلسة لـ $1 مسيرة. المسودات منفصلة عن التغييرات المطبقة.",
        Regex("^Session restored for (\\d+) career\\(s\\)\\. (.*)$") to
            "تمت استعادة الجلسة لـ $1 مسيرة. $2",
        Regex("^The last session was damaged\\. The previous committed session was restored for (\\d+) career\\(s\\)\\.$") to
            "تلفت الجلسة الأخيرة. تمت استعادة الجلسة المحفوظة السابقة لـ $1 مسيرة.",
        Regex("^Changes saved, but the storage did not confirm the commit\\. It will be checked at the next start(.*)$") to
            "تم حفظ التغييرات، لكن التخزين لم يؤكد الحفظ. سيتم فحصه عند التشغيل التالي$1",
        Regex("^Save loaded, but the storage did not confirm the session record\\. It will be checked at the next start\\.$") to
            "تم تحميل ملف الحفظ، لكن التخزين لم يؤكد سجل الجلسة. سيتم فحصه عند التشغيل التالي.",
        Regex("^Reverted, but the storage did not confirm the commit\\. It will be checked at the next start\\.$") to
            "تمت الاستعادة، لكن التخزين لم يؤكد الحفظ. سيتم فحصه عند التشغيل التالي.",
        Regex("^Drafts dropped for (.*?)\\. Applied changes stay in memory\\.$") to
            "تم إسقاط المسودات لـ $1. تبقى التغييرات المطبقة في الذاكرة.",
        Regex("^Reverted (.*?) to the values in the save$") to "تمت استعادة $1 إلى القيم الموجودة في ملف الحفظ",
        Regex("^This is a (.*?) save\\. Switch the editor to (.*?) first\\.$") to
            "هذا ملف حفظ $1. بدّل المحرر إلى $2 أولاً.",
        Regex("^This is not a native-port (.*?) save\\. Pick a backup ZIP or a data\\.bin\\.$") to
            "هذا ليس ملف حفظ $1 بنسخته الأصلية. اختر ملف ZIP احتياطياً أو ملف data.bin.",
        Regex("^This archive holds careers of more than one game \\((.*?) and (.*?)\\)\\. Import one game's backup at a time\\. Nothing was loaded\\.$") to
            "يحتوي هذا الأرشيف على مسيرات من أكثر من لعبة ($1 و$2). استورد نسخة احتياطية للعبة واحدة في المرة. لم يتم تحميل شيء.",
        Regex("^The loaded save has changes that are not exported\\. Importing another save discards them\\.$") to
            "يحتوي ملف الحفظ المحمّل على تغييرات لم يتم تصديرها. استيراد ملف حفظ آخر سيلغيها.",
        Regex("^The folder you picked already holds (.*?)\\. Overwrite it, or save the new file as (.*?)\\?$") to
            "المجلد الذي اخترته يحتوي بالفعل على $1. استبدله، أو احفظ الملف الجديد باسم $2؟",
        Regex("^Enter focus points between 0 and (\\d+)\\.$") to "أدخل نقاط تركيز بين 0 و$1.",
        Regex("^Transfer Budget is invalid for (.*?)\\. Enter a transfer budget the game can show: a multiple of (.*?), up to (.*?) \\((.*?)\\)\\. The save stores the budget in whole steps of (.*?), so a value between two steps cannot be stored\\.$") to
            "ميزانية الانتقالات غير صالحة لـ $1. أدخل ميزانية انتقالات يمكن للعبة عرضها: مضاعفاً لـ $2، بحد أقصى $3 ($4). يخزن ملف الحفظ الميزانية بخطوات كاملة مقدارها $5، لذلك لا يمكن تخزين قيمة بين خطوتين.",
        Regex("^Salary Budget is invalid for (.*)$") to "ميزانية الرواتب غير صالحة لـ $1",
        Regex("^The budget was not applied: (.*?) Nothing was changed\\.$") to
            "لم يتم تطبيق الميزانية: $1 لم يتغير شيء.",
        Regex("^The focus points were not applied: (.*?) Nothing was changed\\.$") to
            "لم يتم تطبيق نقاط التركيز: $1 لم يتغير شيء.",
        Regex("^The revert was not applied: (.*?) Nothing was changed\\.$") to
            "لم يتم تطبيق الاسترجاع: $1 لم يتغير شيء.",
        Regex("^The save was not applied: (.*?) No career in the batch was changed\\.$") to
            "لم يتم تطبيق الحفظ: $1 لم تتغير أي مسيرة في الدفعة.",
        Regex("^Export stage '.*?' failed: (.*)$") to "فشلت مرحلة التصدير: $1",
        Regex("^Export stage '(.*?)' failed: (.*)$") to "فشلت مرحلة '$1' في التصدير: $2",

        // Update dialog
        Regex("^An update is available\\. GitHub release (.*?)\\. This app is (.*?)\\.$") to
            "يتوفر تحديث. إصدار GitHub $1. هذا التطبيق $2.",
        Regex("^You are up to date\\. GitHub release (.*?)\\. This app is (.*?)\\.$") to
            "أنت تستخدم أحدث إصدار. إصدار GitHub $1. هذا التطبيق $2.",
        Regex("^GitHub has no published release yet\\. This app is (.*?)\\.$") to
            "لم ينشر GitHub أي إصدار بعد. هذا التطبيق $1.",
        Regex("^The update check failed: (.*?) This app is (.*?)\\.$") to
            "فشل التحقق من التحديث: $1 هذا التطبيق $2.",
        Regex("^The APK file cannot be verified: (.*?) Open the release page\\.$") to
            "تعذر التحقق من ملف APK: $1 افتح صفحة الإصدار.",
        Regex("^GitHub answered HTTP (\\d+)\\.$") to "أجاب GitHub بـ HTTP $1.",
        Regex("^version (\\d+)$") to "الإصدار $1",
        Regex("^The download failed: (.*)$") to "فشل التنزيل: $1",
        Regex("^Manual salary editing is locked for (.*?): the game's shown-salary formula is not verified yet\\. Only the Transfer Budget is edited\\.\$") to "تعديل الراتب اليدوي مقفل لـ \$1: صيغة الراتب المعروضة في اللعبة غير مؤكدة بعد. يتم تعديل ميزانية الانتقالات فقط.",
        Regex("^(.*) workspace · (.*)\$") to "\$1 مساحة عمل · \$2",
        Regex("^CARD (\\d+)/(\\d+) · (.*)\$") to "بطاقة \$1/\$2 · \$3",
        Regex("^Step (\\d+) of 5 · (.*) · (.*)\$") to "الخطوة \$1 من 5 · \$2 · \$3",
        Regex("^THE SAVE EDITOR ISSUE · (.*)\$") to "عدد محرر ملفات الحفظ · \$1",
        Regex("^TYPHON SCOREBOARD · (.*)\$") to "لوحة نتائج TYPHON · \$1",
        Regex("^Vol\\. 193 · Football data weekly · (.*)\$") to "المجلد 193 · بيانات كرة القدم الأسبوعية · \$1",
        Regex("^• (.*)\$") to "• \$1",
    )
}
