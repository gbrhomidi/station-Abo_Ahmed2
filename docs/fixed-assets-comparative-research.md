# البحث المقارن لشاشة الأصول الثابتة

## الغرض

قورنت أفكار إدارة الأصول في المنصات الثماني المذكورة في متطلبات الشاشة، ثم قورنت بجدول `fixed_assets` وعقود `MainActivity.kt` الحالية. لم تُنقل أي ميزة تحتاج جدولًا أو جسرًا غير موجود.

## الميزات التي تدعمها بنية المشروع الحالية

- سجل أصل قابل للبحث والتصفية مع الكود والاسم والنوع والرقم التسلسلي والحالة والموقع.
- طرق عرض متعددة: بطاقات وجدول وشجرة.
- دورة حياة تشغيلية عبر الحالة، الموقع، تاريخ الشراء، الضمان، بيانات الاستبعاد، وسجل الصيانة/النقل النصي الموجودين في الجدول.
- نموذج إضافة وتعديل مع معرف تلقائي، محطة ومستخدم من الجلسة، فئة مرتبطة بجدول `product_categories` عند توفر جسرها، خرائط، وتواريخ وحقول مالية.
- تقارير من الجسر الحالي مع فلاتر التاريخ والحالة والبحث، وإسقاطات عملية لسجل الأصول والتقييم ودورة الحياة والصيانة والإهلاك.
- تصدير CSV/XLSX واختيار مسار الحفظ ومعاينة الطباعة/PDF عبر `export-runtime.js` وAndroid Bridge.

## نتائج المنصات

### GitHub

تقدم مشاريع Shelf.nu وGLPI وAssetsUp وFixed-Asset-Management أفكار سجل الأصل، الموقع والحيازة، البحث والفلاتر، QR، الحجز، السجل التاريخي، التصدير، الضمان والإهلاك. هذه المشاريع تستخدم تقنيات وقواعد بيانات مختلفة، لذلك استُخدمت كمرجع لتدفق الواجهة فقط. لم يُضف QR أو الحجز أو سجل تدقيق جديد لأن مخطط التطبيق الحالي لا يثبت عقدًا مستقلًا لها.

المصادر: [Shelf.nu](https://github.com/shelf-nu/shelf.nu)، [GLPI](https://github.com/glpi-project/glpi)، [Fixed-Asset-Management](https://github.com/MLefkopoulou/Fixed-Asset-Management)، [AssetsUp](https://github.com/DistinctCodes/AssetsUp).

### GitLab

لم يظهر مشروع موثق لإدارة الأصول الثابتة المالية قابل للإسقاط المباشر. جرد GitLab الأمني يخص المشاريع والثغرات، وبعض المشاريع البحثية أو القوالب غير مكتملة. الاستفادة العملية تقتصر على فكرة التصنيف والبحث، لا على نقل نموذج أو مخطط.

المصادر: [Security inventory](https://docs.gitlab.com/user/application_security/security_inventory/)، [قضية نموذج الأصول](https://gitlab.com/gitlab-org/gitlab/-/issues/416593)، [Core Ocean](https://gitlab.com/coreoceantesting/it-assets-management)، [fixed-asset](https://gitlab.com/hassan_mehedee/fixed-asset).

### Bitbucket

المشروع المتحقق منه هو نظام مخزون تعليمي قديم، ويثبت أفكار الوصف ورقم المنتج والموقع والقيمة، لكنه لا يثبت دورة حياة أصل ثابت أو إهلاكًا. لم تُنقل جداول أو DAO منه.

المصدر: [Inventory Management System](https://bitbucket.org/mdoucette/inventory-management-system).

### Product Hunt

يوثق Bulbthings سجلًا مركزيًا للأصول، الوثائق والصور، QR، الحجز، الصيانة، المواقع والتعاون المحمول. استُخدمت هذه الأنماط لتقوية العرض والتقارير فقط؛ أما الحجز والتنبيهات والصيانة المنفصلة فتحتاج مخططًا أو عقودًا إضافية.

المصادر: [Bulbthings على Product Hunt](https://www.producthunt.com/products/bulbthings)، [Asset inventory and tracking](https://bulbthings.com/solutions/asset-inventory-and-tracking-software).

### Indie Hackers

يوثق Reftab إسناد الأصل لمستخدم أو موقع، الإعارة والإرجاع، الجرد، الصيانة، الضمان، الباركود والاستيراد والتصدير. القابل للتطبيق هنا هو عرض الحالة والموقع والحقول الحالية؛ لم تُضف علاقات عهدة أو باركود جديدة دون عقد.

المصادر: [قصة Reftab](https://www.indiehackers.com/post/from-frustration-to-saas-how-i-turned-a-tough-task-into-a-business-ydumTQwIcV4chB0aHheX)، [Hardware asset management](https://www.reftab.com/product/hardware-asset-management).

### BetaList

تؤكد صفحات Shelf.nu وGenuity أفكار QR، المواقع، الحيازة، البحث، الحجز، التدقيق، الضمان والتقارير. لكنها منصات SaaS أو متعددة الخدمات؛ لذلك لم تُعامل كعقود Android أو SQLite للمشروع.

المصادر: [Shelf.nu](https://betalist.com/startups/shelf-nu)، [Genuity](https://betalist.com/startups/genuity)، [Shelf features](https://www.shelf.nu/features).

### Devpost

تقدم مشاريع Corporate Asset Management System وAT4C وFacilitrack وHAMS أفكار دورة الحياة، البحث متعدد المعايير، الإسناد، الحالة، المجلدات والصيانة. أما الصلاحيات والمزامنة السحابية وQR وAR والتنبيهات فتحتاج خدمات أو جداول غير مثبتة هنا.

المصادر: [Corporate Asset Management System](https://devpost.com/software/corporate-asset-management-system)، [AT4C](https://devpost.com/software/asset-tracker-for-cloud-at4c)، [Facilitrack](https://devpost.com/software/facilitrack)، [HAMS](https://devpost.com/software/healthcare-asset-manager-hammer).

### Kaggle

تتضمن مجموعة SAP بيانات أصل رئيسية وتصنيفًا وشركة ومراكز تكلفة ومستندات شراء، بينما يركز دفتر CAPEX على ميزانية الإنفاق الرأسمالي. هذه مراجع تحليلية وليست تطبيقات Android/SQLite؛ لم تُضف حقولًا مالية غير موجودة.

المصادر: [SAP dataset](https://www.kaggle.com/datasets/mustafakeser4/sap-dataset-bigquery-dataset/data)، [CAPEX budgeting](https://www.kaggle.com/code/quantumgoat/capital-expenditure-capex-budgeting)، [BigQuery public data](https://cloud.google.com/bigquery/public-data).

## قرار التنفيذ

حُصرت التغييرات في شاشة الأصول وطبقة العرض والتفاعل، مع استعمال الجسور الحالية فقط: `getFixedAssetRecords` و`generateFixedAssetReport` و`saveFixedAssetRecord` و`updateFixedAssetRecord` و`deleteFixedAssetRecord` و`getProductCategoryPage` و`getCurrentStationProfile` و`getCurrentUser` و`openNativeMapPicker` وطبقة التصدير والطباعة. لم يُغيّر مخطط SQLite أو `MainActivity.kt` أو `DatabaseHelper.kt`.
