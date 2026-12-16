# Как Tapex отличает демо от полной книги

[Следующая проверка на 50 файлах с десяти других сайтов](demo-publishers.md)

Проверка 16–17 декабря 2026 года для версии 0.18.125. Взяли по пять разных платных книг с открытым фрагментом из десяти [разделов Литрес](https://www.litres.ru/pages/new_genres/). В каждом разделе проверили два FB2 в ZIP, два EPUB и один TXT. Пропускали повторные названия, недоступные форматы и файлы больше 9 МБ. Для каждой позиции проверили один формат. Разделы указаны по каталогу магазина.

## Признаки в конце фрагмента

| Признак | Сколько файлов | Как используется |
|---|---:|---|
| «Конец ознакомительного фрагмента» | 50 из 50 | Ищем рядом предложение получить полную книгу или проверяем, что на этом текст закончился. |
| Служебный атрибут `id="litres_trial_promo"` | 40 из 40 размеченных файлов | Сильный признак для FB2 и EPUB. У TXT нет разметки. |
| Указание поставщика текста | 50 из 50 | Само по себе встречается и в полных книгах. |
| Предложение прочитать целиком и приобрести полную версию | 50 из 50 | Подтверждает заголовок фрагмента. |
| Пояснение о способах оплаты | 50 из 50 | Не требуется для срабатывания. |

У 11 из 50 заголовок окончания находится дальше чем за тысячу символов от конца текста. Самое большое расстояние — 46 945 символов в [«Психологии влияния»](https://www.litres.ru/pub/t/6994167.epub). В EPUB у 13 книг отметка находится в последнем документе порядка чтения, у шести в предпоследнем и у одной в третьем с конца. В FB2 после основного текста могут идти примечания и изображения в base64. Поэтому поиск по последним байтам файла ненадёжен.

## Как работала проверка в 0.18.125

- Когда книга появляется в библиотеке, Tapex проверяет её в фоновом потоке. Сетевых запросов к магазину нет. Результат сохраняется для пути, размера и времени изменения файла.
- FB2, FBZ, ZIP с одной подходящей книгой и TXT проверяются блоками с перекрытием в пределах первого МиБ. В FB2 проверка останавливается на начале двоичных вложений. Для EPUB используются четыре последних элемента порядка чтения, до 512 КиБ каждый. Для архивов от поставщика документов нужен известный размер до 12 МиБ.
- Красная метка исчезает после успешной загрузки книги в читалке. Открытие меню и ошибка загрузки её не сбрасывают. Для ранее открытых книг учитывается история чтения.
- Заголовок книги, имя файла, размер, одиночное упоминание магазина или покупки сами по себе не считаются признаком. Обрезанные фрагменты без служебной отметки и без явной концовки могут остаться без метки.
- Android-проверка на эмуляторе распознала 50 из 50 в этой выборке. Правила подбирались по этим же фрагментам. Результат не измеряет точность на других магазинах, а также частоту ложных срабатываний на полных книгах. PDF и сканы не проверяются. TXT учитывается, если в библиотеке разрешён этот формат.

## Проверенные книги

Ссылки на названия ведут на страницы книг. Ссылки на формат открывают проверявшийся публичный фрагмент. Расстояние измерено от начала заголовка окончания до конца текста после удаления разметки и свёртки пробелов. Для FB2 исключены двоичные вложения. В EPUB документы прочитаны в порядке spine.

### [Фэнтези](https://www.litres.ru/genre/drakony-5230/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 1 | [Демон, красавица и дракон](https://www.litres.ru/book/a-rayner/demon-krasavica-i-drakon-73588653/) | Анастасия Райнер | [FB2.ZIP](https://www.litres.ru/pub/t/73588653.fb2.zip) | 525 |
| 2 | [Пари на дракона](https://www.litres.ru/book/anastasiya-milovanova-33131848/pari-na-drakona-71648809/) | Анастасия Милованова | [EPUB](https://www.litres.ru/pub/t/71648809.epub) | 397 |
| 3 | [Лечу фамильяров, Дракона не предлагать!](https://www.litres.ru/book/aleksandra-m-kuznecova/lechu-familyarov-drakona-ne-predlagat-73265164/) | Александра М Кузнецова | [TXT](https://www.litres.ru/pub/t/73265164.txt) | 497 |
| 4 | [Академия Сейгард. Темный Владыка](https://www.litres.ru/book/anna-sinner/akademiya-seygard-temnyy-vladyka-73170908/) | Анна Синнер | [FB2.ZIP](https://www.litres.ru/pub/t/73170908.fb2.zip) | 397 |
| 5 | [Академия Сейгард. По Следу Бестии](https://www.litres.ru/book/anna-sinner/akademiya-seygard-po-sledu-bestii-73896668/) | Анна Синнер | [EPUB](https://www.litres.ru/pub/t/73896668.epub) | 397 |

### [Исторические детективы](https://www.litres.ru/genre/istoricheskie-5258/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 6 | [Навязанная игра](https://www.litres.ru/book/aleksey-grishin/navyazannaya-igra-69028861/) | Алексей Гришин | [FB2.ZIP](https://www.litres.ru/pub/t/69028861.fb2.zip) | 397 |
| 7 | [Старые леди и убийство из давнего прошлого](https://www.litres.ru/book/elena-sharkova-33636952/starye-ledi-i-ubiistvo-iz-davnego-proshlogo-74737558/) | Елена Шаркова | [EPUB](https://www.litres.ru/pub/t/74737558.epub) | 397 |
| 8 | [Лиссабонский узел](https://www.litres.ru/book/alesya-kuznecova/lissabonskii-uzel-74520232/) | Алеся Кузнецова | [TXT](https://www.litres.ru/pub/t/74520232.txt) | 471 |
| 9 | [Тень княгини](https://www.litres.ru/book/alesya-kuznecova/ten-knyagini-73555971/) | Алеся Кузнецова | [FB2.ZIP](https://www.litres.ru/pub/t/73555971.fb2.zip) | 397 |
| 10 | [Ледяной плен Корсакова](https://www.litres.ru/book/igor-evdokimov/ledyanoy-plen-korsakova-75186116/) | Игорь Евдокимов | [EPUB](https://www.litres.ru/pub/t/75186116.epub) | 1 202 |

### [Психология](https://www.litres.ru/genre/knigi-psihologiya-5021/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 11 | [Стоицизм для разведчиков](https://www.litres.ru/book/elena-vavilova-18542278/stoicizm-dlya-razvedchikov-75167371/) | Елена Вавилова и др. | [FB2.ZIP](https://www.litres.ru/pub/t/75167371.fb2.zip) | 397 |
| 12 | [Непервая любовь. Исповедь горя и радости](https://www.litres.ru/book/margarita-simonyan/nepervaya-lubov-ispoved-gorya-i-radosti-74388371/) | Маргарита Симоньян | [EPUB](https://www.litres.ru/pub/t/74388371.epub) | 614 |
| 13 | [Атомные привычки. Как приобрести хорошие привычки и избавиться от плохих](https://www.litres.ru/book/dzheyms-klir/atomnye-privychki-kak-priobresti-horoshie-privychki-i-izbavit-48514275/) | Джеймс Клир | [TXT](https://www.litres.ru/pub/t/48514275.txt) | 2 854 |
| 14 | [Думай медленно… Решай быстро](https://www.litres.ru/book/daniel-kaneman/dumay-medlenno-reshay-bystro-6444517/) | Даниэль Канеман | [FB2.ZIP](https://www.litres.ru/pub/t/6444517.fb2.zip) | 477 |
| 15 | [Новая версия: Измени себя, не изменяя себе](https://www.litres.ru/book/andrey-doronichev/novaya-versiya-izmeni-sebya-ne-izmenyaya-sebe-74277206/) | Андрей Дороничев | [EPUB](https://www.litres.ru/pub/t/74277206.epub) | 495 |

### [Детская фантастика](https://www.litres.ru/genre/fantastika-5108/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 16 | [Болтоплюши](https://www.litres.ru/book/grigorii-kros-34331269/boltopliushi-75242809/) | Григорий Крос | [FB2.ZIP](https://www.litres.ru/pub/t/75242809.fb2.zip) | 397 |
| 17 | [ГАСТРОЛЕС](https://www.litres.ru/book/galina-brovchenko/gastroles-72469357/) | ГАЛИНА БРОВЧЕНКО | [EPUB](https://www.litres.ru/pub/t/72469357.epub) | 397 |
| 18 | [Толик против Борьки, или Зачем нужны драки](https://www.litres.ru/book/alena-sergeevna-katkova/tolik-protiv-borki-ili-zachem-nuzhny-draki-74054806/) | Алёна Сергеевна Каткова | [TXT](https://www.litres.ru/pub/t/74054806.txt) | 503 |
| 19 | [Метро, поезд и Вселенная Джека - приключения захватывающие и невероятные.](https://www.litres.ru/book/onufriy-peskarik/metro-poezd-i-vselennaya-dzheka-73888799/) | Онуфрий Пескарик | [FB2.ZIP](https://www.litres.ru/pub/t/73888799.fb2.zip) | 397 |
| 20 | [Мой зелёный Дед Мороз](https://www.litres.ru/book/marina-usik/moy-zelenyy-ded-moroz-72844417/) | Марина Усик | [EPUB](https://www.litres.ru/pub/t/72844417.epub) | 397 |

### [Экономика](https://www.litres.ru/genre/ekonomika-5052/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 21 | [Антихрупкость. Как извлечь выгоду из хаоса](https://www.litres.ru/book/nassim-nikolas-taleb/antihrupkost-kak-izvlech-vygodu-iz-haosa-6564681/) | Нассим Николас Талеб | [FB2.ZIP](https://www.litres.ru/pub/t/6564681.fb2.zip) | 5 513 |
| 22 | [Как устроена экономика. Простое и доступное объяснение сложных понятий](https://www.litres.ru/book/ha-dzhun-chang/kak-ustroena-ekonomika-9361857/) | Ха-Джун Чанг | [EPUB](https://www.litres.ru/pub/t/9361857.epub) | 11 268 |
| 23 | [Карта культурных различий. Как люди думают, руководят и добиваются целей в международной среде](https://www.litres.ru/book/erin-meyer-17553327/karta-kulturnyh-razlichiy-kak-ludi-dumaut-rukovodyat-i-39335807/) | Эрин Мейер | [TXT](https://www.litres.ru/pub/t/39335807.txt) | 791 |
| 24 | [Почему одни страны богатые, а другие бедные. Происхождение власти, процветания и нищеты](https://www.litres.ru/book/daron-asemoglu/pochemu-odni-strany-bogatye-a-drugie-bednye-proishozhdenie-10748980/) | Дарон Аджемоглу и др. | [FB2.ZIP](https://www.litres.ru/pub/t/10748980.fb2.zip) | 3 270 |
| 25 | [Поражение Запада](https://www.litres.ru/book/emmanuel-todd-33203503/porazhenie-zapada-71210908/) | Эммануэль Тодд | [EPUB](https://www.litres.ru/pub/t/71210908.epub) | 6 543 |

### [Приключения](https://www.litres.ru/genre/knigi-priklucheniya-5006/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 26 | [Сын помещика 17](https://www.litres.ru/book/nikita-semin-33132748/syn-pomeshchika-17-75180399/) | Никита Семин | [FB2.ZIP](https://www.litres.ru/pub/t/75180399.fb2.zip) | 397 |
| 27 | [Абиссинец 1891. Том 12](https://www.litres.ru/book/nasonovsky/abissinets-1891-tom-12-75159134/) | Сергей Насоновский и др. | [EPUB](https://www.litres.ru/pub/t/75159134.epub) | 397 |
| 28 | [Маскарад хищников](https://www.litres.ru/book/sergey-staridi/maskarad-hischnikov-73178277/) | Сергей Стариди | [TXT](https://www.litres.ru/pub/t/73178277.txt) | 471 |
| 29 | [Ревизор: возвращение в СССР 68](https://www.litres.ru/book/serzh-vinterkey/revizor-vozvrashchenie-v-sssr-68-75068493/) | Серж Винтеркей | [FB2.ZIP](https://www.litres.ru/pub/t/75068493.fb2.zip) | 397 |
| 30 | [Эльфийское стекло 3](https://www.litres.ru/book/katerina-aleshina/el-fiiskoe-steklo-3-74307984/) | Катерина Алёшина | [EPUB](https://www.litres.ru/pub/t/74307984.epub) | 397 |

### [История](https://www.litres.ru/genre/populyarno-ob-istorii-201727/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 31 | [Закопанный мир. Катастрофа XVII века](https://www.litres.ru/book/roman-ivanov-32907718/zakopannyy-mir-katastrofa-xvii-veka-74340783/) | Роман Иванов | [FB2.ZIP](https://www.litres.ru/pub/t/74340783.fb2.zip) | 397 |
| 32 | [Бражники и блудницы. Как жили, любили и умирали поэты Серебряного века](https://www.litres.ru/book/maksim-zhegalin/brazhniki-i-bludnicy-kak-zhili-lubili-i-umirali-poety-sere-72243091/) | Максим Жегалин | [EPUB](https://www.litres.ru/pub/t/72243091.epub) | 509 |
| 33 | [Гибель империи. Российский урок](https://www.litres.ru/book/arhimandrit-tihon-shevkunov/gibel-imperii-rossiyskiy-urok-70751089/) | митрополит Тихон (Шевкунов) | [TXT](https://www.litres.ru/pub/t/70751089.txt) | 9 558 |
| 34 | [Мобилизованная нация. Германия 1939–1945](https://www.litres.ru/book/nikolas-stargardt/mobilizovannaya-naciya-germaniya-1939-1945-64019576/) | Николас Старгардт | [FB2.ZIP](https://www.litres.ru/pub/t/64019576.fb2.zip) | 4 634 |
| 35 | [Все загадки мировой истории](https://www.litres.ru/book/edvard-radzinskiy/vse-zagadki-mirovoy-istorii-67031896/) | Эдвард Радзинский | [EPUB](https://www.litres.ru/pub/t/67031896.epub) | 397 |

### [Юмор](https://www.litres.ru/genre/knigi-umor-5013/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 36 | [Птички на проводе](https://www.litres.ru/book/olga-stanislavovna-nazarova/ptichki-na-provode-74952222/) | Ольга Назарова | [FB2.ZIP](https://www.litres.ru/pub/t/74952222.fb2.zip) | 397 |
| 37 | [Орловские полёты](https://www.litres.ru/book/olga-stanislavovna-nazarova/orlovskie-polioty-74679167/) | Ольга Назарова | [EPUB](https://www.litres.ru/pub/t/74679167.epub) | 397 |
| 38 | [Без прелюдий](https://www.litres.ru/book/natalya-shagaeva-31965236/bez-preliudii-74788662/) | Наталья Шагаева | [TXT](https://www.litres.ru/pub/t/74788662.txt) | 476 |
| 39 | [Лысая прелесть, пушистое чудовище и оторва](https://www.litres.ru/book/lana-svetlaya-33402046/lysaia-prelest-pushistoe-chudovishche-i-otorva-74495448/) | Лана Светлая | [FB2.ZIP](https://www.litres.ru/pub/t/74495448.fb2.zip) | 397 |
| 40 | [Сибирский нянь](https://www.litres.ru/book/sasha-chernikova/sibirskii-nian-74723613/) | Саша Черникова | [EPUB](https://www.litres.ru/pub/t/74723613.epub) | 397 |

### [Путешествия](https://www.litres.ru/genre/puteshestviyah-5094/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 41 | [Декаданс](https://www.litres.ru/book/irina-laru/dekadans-74028666/) | Ирина Лару | [FB2.ZIP](https://www.litres.ru/pub/t/74028666.fb2.zip) | 503 |
| 42 | [Курортный переполох](https://www.litres.ru/book/olga-gudkova-33402019/kurortnyy-perepoloh-72086101/) | Ольга Гудкова | [EPUB](https://www.litres.ru/pub/t/72086101.epub) | 397 |
| 43 | [Северная сага. Лесной Кот](https://www.litres.ru/book/vyacheslav-olegovich-kalinin/severnaya-saga-lesnoy-kot-70050958/) | Вячеслав Олегович Калинин | [TXT](https://www.litres.ru/pub/t/70050958.txt) | 1 190 |
| 44 | [Поздняя магнолия](https://www.litres.ru/book/elena-budzinskaya/pozdnyaya-magnoliya-72749224/) | Елена Будзинская | [FB2.ZIP](https://www.litres.ru/pub/t/72749224.fb2.zip) | 397 |
| 45 | [Эверест. Смертельное восхождение](https://www.litres.ru/book/anatoliy-nikolaevich-bukreev/everest-smertelnoe-voshozhdenie-11645988/) | Анатолий Букреев и др. | [EPUB](https://www.litres.ru/pub/t/11645988.epub) | 2 549 |

### [Личная эффективность](https://www.litres.ru/genre/lichnaya-effektivnost-5064/)

| № | Книга | Автор по каталогу | Фрагмент | Знаков до конца |
|---:|---|---|---|---:|
| 46 | [Твой рюкзак 2.0 Легенда о себе. Как перестать играть по чужим правилам](https://www.litres.ru/book/aleksandr-shurkin/tvoy-rukzak-2-0-legenda-o-sebe-kak-perestat-igrat-po-chu-73523546/) | Александр Шуркин | [FB2.ZIP](https://www.litres.ru/pub/t/73523546.fb2.zip) | 397 |
| 47 | [ПОТОК. ВСЕЛЕННАЯ ДО МУРАШЕК](https://www.litres.ru/book/valerii-anisovich-34083098/potok-vselennaia-do-murashek-74531553/) | Валерий Анисович | [EPUB](https://www.litres.ru/pub/t/74531553.epub) | 397 |
| 48 | [Биохакинг: Полная перепрошивка](https://www.litres.ru/book/andrey-raynhart/biohaking-polnaya-pereproshivka-73549884/) | Андрей Райнхарт | [TXT](https://www.litres.ru/pub/t/73549884.txt) | 484 |
| 49 | [Биохакинг подсознания: 21 день до новой версии себя](https://www.litres.ru/book/andrey-raynhart/biohaking-podsoznaniya-21-den-do-novoy-versii-sebya-72504145/) | Андрей Райнхарт | [FB2.ZIP](https://www.litres.ru/pub/t/72504145.fb2.zip) | 397 |
| 50 | [Психология влияния. 7-е расширенное издание](https://www.litres.ru/book/robert-chaldini/psihologiya-vliyaniya-7-e-rasshirennoe-izdanie-6994167/) | Роберт Чалдини | [EPUB](https://www.litres.ru/pub/t/6994167.epub) | 46 945 |
