# Как заканчиваются фрагменты на разных площадках

Проверка 17 декабря 2026 года в Tapex 0.18.126. Вторую выборку собрали отдельно от [50 фрагментов Литрес](demo-fragments.md). Это 50 других книг с десяти сайтов, 40 PDF и 10 EPUB. Ссылки в таблице ведут на сами ознакомительные файлы. Сравнили их содержимое, последовательность страниц, ссылки и тексты, которые доступны читалке на Android 15. Все 50 файлов различаются по SHA-256. В выборке есть книги на русском, украинском и английском языках.

**Tapex распознал 31 из 50 фрагментов.** У остальных 19 не нашлось достаточно надёжного признака в проверенном тексте или ссылках. Конец предложения, обрыв на полуслове и малое число страниц встречаются и в полных документах. Такие файлы оставляем без метки.

## Проверенные признаки

| Источник | Наблюдение | С меткой |
|---|---|---:|
| Северная сказка | За сообщением о конце фрагмента следует приглашение приобрести полную версию в лавке. После приглашения бывает ещё до 13 страниц. | 6 из 6 |
| Деловая среда | За заголовком конца фрагмента предлагают купить полную версию и продолжить чтение. На странице есть ссылки на два магазина. | 2 из 2 |
| Info-Master | Две формулировки об окончании ознакомительного фрагмента и ссылка на полную версию. После них есть ещё страница об авторе. | 2 из 2 |
| Numilog | Автор благодарит за интерес к ознакомительной версии книги и даёт адрес покупки. | 1 из 1 |
| Чёрная сотня | Сообщение «Вы прочитали ознакомительный фрагмент» сопровождается описанием полной книги или предложением её приобрести. | 4 из 4 |
| МИФ | Подпись про бесплатные главы плюс адрес издательства с меткой кампании `read-chapter` или `get-chapter`. Android иногда возвращает надпись без пробелов. | 4 из 4 |
| БХВ | Файл заканчивается на обычной странице учебника. | 0 из 4 |
| Альпина | В шести фрагментах есть «Полная версия» рядом с адресом книги в каталоге издательства. У остальных семи такого указателя не нашли. | 6 из 13 |
| Эксмо | В конце обычный художественный текст. | 0 из 4 |
| Leanpub | Вместо пропущенных глав указано, что раздел недоступен в образце, и предложена покупка на Leanpub. В четырёх книгах есть только обычный текст или конец главы. | 6 из 10 |

## Что можно узнать из файла

### Защита от ложных срабатываний

Цитаты из уведомлений, одиночный идентификатор разметки и слово «демо» в заголовке не должны включать метку. Для Литрес проверяются ссылка, предложение полной версии, платёжный текст и окончание основного текста перед примечаниями. В FB2 и EPUB дополнительно нужен служебный атрибут. В EPUB после документа с уведомлением допускаются файлы примечаний. Для Leanpub нужны как минимум две ссылки с сообщениями о недоступных главах. В PDF используются конкретные сочетания фраз, адресов и положения страницы. Уведомление Rideró в TXT должно занимать последний отдельный абзац.

Для контрольной проверки взяли служебные блоки из 50 фрагментов Литрес, вставили их в середину тестовых файлов и добавили продолжение главы. На эмуляторе Android 15 читалка не пометила ни один из этих 50 файлов. Если полная книга дословно воспроизводит оформление и содержимое служебной страницы в самом конце, без внешнего источника установить полноту однозначно нельзя.

Для PDF с текстовым слоем читалка проверяет до 16 страниц с конца на Android 15 и новее. Текст с картинок не распознаётся. Если PDF отключён в фильтре библиотеки, проверка сама его не включает. Для EPUB учитываются последние четыре документа в порядке чтения, до 1 МиБ каждого. Запросов на сайты для распознавания нет.

Дополнительно проверили веб-отрывки. В [Rideró](https://ridero.ru/books/samopomosh_pri_stresse_i_trevoge/freeText/) предложение купить книгу находится в отдельном блоке сайта. В [Яндекс Книгах](https://books.yandex.ru/books/pravila-zhizni-i-biznesa-MBjiIDAg/read-online) пометка о бесплатном фрагменте и переход в читалку тоже находятся вне основного текста. Эти страницы не входят в число 50 файлов. Если сохранённый TXT заканчивается отдельной строкой с предупреждением Rideró, Tapex распознает и его.

Результаты повторяют выборку, по которой выбирали правила. Они не показывают долю ложных срабатываний на полных книгах. Проверки отдельных ложных совпадений есть в [ShelfTransferTest](../tests/reader/ShelfTransferTest.java).

## Файлы

Для PDF указаны номер страницы с признаком и общее число страниц. У части изданий «Альпины» ссылка повторяется, тогда указано последнее вхождение. Пометка «Нет» означает, что Tapex оставляет книгу без ярлыка.

| № | Сайт | Книга и открытый фрагмент | Формат | Признак | Страница |
|---:|---|---|---|---|---|
| 1 | Северная сказка | [Люди и духи](https://northernfable.ru/upload/oznakomitelnyy-fragment/ludi-i-duhi.pdf) | PDF | Лавка | 30 из 37 |
| 2 | Северная сказка | [Что знают боги?](https://northernfable.ru/upload/oznakomitelnyy-fragment/chto-znayut-bogi.pdf) | PDF | Лавка | 33 из 37 |
| 3 | Северная сказка | [Наузы. Славянская магия узелков](https://northernfable.ru/upload/oznakomitelnyy-fragment/magiya-nauz.pdf) | PDF | Лавка | 18 из 25 |
| 4 | Северная сказка | [Стихийная магия Камня Алатырь](https://northernfable.ru/upload/oznakomitelnyy-fragment/magiya-kamney.pdf) | PDF | Лавка | 36 из 47 |
| 5 | Северная сказка | [Магия свечей. Чудесные северные обряды](https://northernfable.ru/upload/oznakomitelnyy-fragment/magiya-svechey.pdf) | PDF | Лавка | 29 из 31 |
| 6 | Северная сказка | [Наследие Богини Макошь](https://northernfable.ru/upload/oznakomitelnyy-fragment/nasledie-bogini-makosh.pdf) | PDF | Лавка | 20 из 33 |
| 7 | Деловая среда | [Бизнес-хаки](https://cdn.dasreda.ru/storage-data/e014437c-2a46-47ca-bb21-b4a6740c0c43/bizneshaki_oznakomitel-nyi_fragment_upd.pdf) | PDF | Продолжить чтение | 16 из 16 |
| 8 | Деловая среда | [неЖЕНСКОЕ ДЕЛО](https://cdn.dasreda.ru/storage-data/b497cdae-b821-4381-a72f-57f748c7fabb/neyoenskoe_delo_oznakomitel-nyi_fragment_2upd.pdf) | PDF | Продолжить чтение | 19 из 19 |
| 9 | Info-Master | [Lazarus IDE](https://info-master.su/books/lazarus-ide/lazarus-ide-demo.pdf) | PDF | Учебное пособие | 42 из 43 |
| 10 | Info-Master | [Объектно-ориентированное программирование](https://info-master.su/books/oop/oop-demo.pdf) | PDF | Учебное пособие | 24 из 25 |
| 11 | Numilog | [Попутчица](https://excerpts.numilog.com/books/9789984899022.pdf) | PDF | Версия | 12 из 12 |
| 12 | Чёрная сотня | [Кодекс чести русскаго офицера](https://chernaya100.com/media/fragments/kulchitsky-officer_681b7ac18ca0e.pdf) | PDF | Вы прочитали | 12 из 12 |
| 13 | Чёрная сотня | [Чужой среди своих](https://chernaya100.com/media/fragments/bezsonov-svoi_681f61a9ce8ed.pdf) | PDF | Вы прочитали | 17 из 17 |
| 14 | Чёрная сотня | [Книга Z. Том 1](https://chernaya100.com/media/fragments/book-z_681f5479df1fd.pdf) | PDF | Вы прочитали | 25 из 25 |
| 15 | Чёрная сотня | [Посетитель](https://chernaya100.com/media/fragments/manchenko-visitor_681d32e8eeada.pdf) | PDF | Вы прочитали | 15 из 16 |
| 16 | МИФ | [Кошелёк или жизнь](https://www.mann-ivanov-ferber.ru/assets/files/bookparts-new/koshelek-ili-zhizn/new_koshelek_ili_jizn_read_stamped.pdf) | PDF | Ссылка на главу | 15 из 15 |
| 17 | МИФ | [Дизайн пользовательского опыта](https://www.mann-ivanov-ferber.ru/assets/media/files-2/dizajn-polzovatelskogo-opyta/Dizain_polzovatelskogo_opyta_mail_stamped.pdf) | PDF | Ссылка на главу | 8 из 8 |
| 18 | МИФ | [Вечера в книжном Морисаки](https://www.mann-ivanov-ferber.ru/assets/media/files-3/days-at-the-morisaki-bookshop-2/VecheraMorisaki_mail_stamped.pdf) | PDF | Ссылка на главу | 15 из 15 |
| 19 | МИФ | [Финансовый ежедневник](https://www.mann-ivanov-ferber.ru/assets/files/bookparts/finansovyj_ezhednevnik/Yezhednevnik_read_stamped.pdf) | PDF | Ссылка на главу | 21 из 21 |
| 20 | БХВ | [Начинаем программировать на Python](https://bhv.ru/wp-content/uploads/wpallimport/files/pdfki/view_2839_978-5-9775-6803-6.pdf) | PDF | Нет | — |
| 21 | БХВ | [Разработка Android-приложений с нуля](https://bhv.ru/wp-content/uploads/wpallimport/files/pdfki/view_2872_978-5-9775-6855-5.pdf) | PDF | Нет | — |
| 22 | БХВ | [Искусственный интеллект с LangChain](https://bhv.ru/wp-content/uploads/wpallimport/files/pdfki/3201_978-5-9775-2150-5.pdf) | PDF | Нет | — |
| 23 | БХВ | [Программирование в Linux. Самоучитель](https://bhv.ru/wp-content/uploads/wpallimport/files/pdfki/view_2078_978-5-9775-0744-8.pdf) | PDF | Нет | — |
| 24 | Альпина | [Назову себя Гантенбайн](https://alpinabook.ru/upload/iblock/463/dxg9ryv73hcbm94qllhe9hrv1v53ktbe/Nazovu%20sebya_1-30.pdf) | PDF | Нет | — |
| 25 | Альпина | [Терра](https://alpinabook.ru/upload/iblock/e60/jm4v863wika899zkpzx5xvm0yxhp522e/Terra_2_v_1_LISTALKA.pdf) | PDF | Нет | — |
| 26 | Альпина | [Раскройте это дело! Убийства в Бангкоке](https://alpinabook.ru/upload/iblock/464/nwmnvfvls3emo5fipj25cn58ax06xxi4/1.pdf) | PDF | Нет | — |
| 27 | Альпина | [Не мой цирк, не мои обезьяны](https://alpinabook.ru/upload/iblock/8ad/vk8791q1njhoya6ppopn8vl7m4j0szyl/Listalka_Cirk.pdf) | PDF | Нет | — |
| 28 | Альпина | [Ребенок, который учится сам](https://alpinabook.ru/upload/iblock/cf5/ifoo27ry22j74ov2u66zynhud3sn28in/Rebenok_LISTALKA.pdf) | PDF | Нет | — |
| 29 | Альпина | [Снежный день и другие истории](https://alpinabook.ru/upload/iblock/f8b/b5n1b338xwztpjetqi4pk5733iplhnqo/1.pdf) | PDF | Нет | — |
| 30 | Альпина | [Конни идёт за покупками](https://alpinabook.ru/upload/iblock/b86/b86f92b9c1fd8874e9b131e2da003936.pdf) | PDF | Полная версия | 6 из 6 |
| 31 | Альпина | [Конни делает печенье](https://alpinabook.ru/upload/iblock/c65/c658ac24585adad26340574658385f4b.pdf) | PDF | Нет | — |
| 32 | Альпина | [Конни идёт в зоопарк](https://alpinabook.ru/upload/iblock/3e2/3e24c9a4eea7b75a96c453e4bf5d7f1a.pdf) | PDF | Полная версия | 8 из 8 |
| 33 | Альпина | [Неслучайная случайность](https://alpinabook.ru/upload/iblock/03d/e7p5kv3nsaai2pwn7n3yeiroo5asd1yu.pdf) | PDF | Полная версия | 30 из 30 |
| 34 | Альпина | [Тёмная сторона изобилия](https://alpinabook.ru/upload/iblock/1b4/4pyxl8xpqdfwmlj6ezbbh88app24neba.pdf) | PDF | Полная версия | 9 из 9 |
| 35 | Альпина | [Как мы видим](https://alpinabook.ru/upload/iblock/2b9/fum846bejypa1dp7oz2uezs53qfkovrg.pdf) | PDF | Полная версия | 17 из 17 |
| 36 | Альпина | [Прицельное мышление](https://alpinabook.ru/upload/iblock/396/u81bkplprrhbdytbtbsm0bnup9rij8ss.pdf) | PDF | Полная версия | 31 из 31 |
| 37 | Эксмо | [Королева ничего](https://cdn.eksmo.ru/v2/ITD000000001517749/PDF/ITD000000001517749.pdf) | PDF | Нет | — |
| 38 | Эксмо | [Жестокий принц](https://cdn.eksmo.ru/v2/ITD000000001517745/PDF/ITD000000001517745.pdf) | PDF | Нет | — |
| 39 | Эксмо | [Академия Даркберч. Прах и крылья](https://cdn.eksmo.ru/v2/ITD000000001505617/PDF/ITD000000001505617.pdf) | PDF | Нет | — |
| 40 | Эксмо | [Сверхъестественно твой, кот](https://cdn.eksmo.ru/v2/ITD000000001492991/PDF/ITD000000001492991.pdf) | PDF | Нет | — |
| 41 | Leanpub | [JavaScript. Отличные советы](https://leanpub.com/javascript-awesome-tips-russian/sample.epub) | EPUB | Нет | — |
| 42 | Leanpub | [Kubernetes на практике](https://leanpub.com/thekubernetesbook-russian/sample.epub) | EPUB | Нет | — |
| 43 | Leanpub | [Функциональное мышление в PHP](https://leanpub.com/thinkingfunctionallyinphprussian/sample.epub) | EPUB | Заглушки глав | — |
| 44 | Leanpub | [Величие Vue.js 2](https://leanpub.com/vuejs2-russian/sample.epub) | EPUB | Нет | — |
| 45 | Leanpub | [Ready (Українське Видання)](https://leanpub.com/ready-uk/sample.epub) | EPUB | Заглушки глав | — |
| 46 | Leanpub | [Патерни Розробки Застосунків із Використанням ШІ (Українське Видання)](https://leanpub.com/patterns-of-application-development-using-ai-uk/sample.epub) | EPUB | Заглушки глав | — |
| 47 | Leanpub | [Си для встраиваемых систем](https://leanpub.com/c_for_embedded_systems/sample.epub) | EPUB | Нет | — |
| 48 | Leanpub | [Nobody but Us: A History of Cray Research's Software and the Building of the World's Fastest Supercomputer](https://leanpub.com/nobody-but-us/sample.epub) | EPUB | Заглушки глав | — |
| 49 | Leanpub | [The Wizard's Lens: Learn to Think Like AI](https://leanpub.com/wizards-lens/sample.epub) | EPUB | Заглушки глав | — |
| 50 | Leanpub | [The AI Coverup: Are We Really Hallucinating?](https://leanpub.com/tradecraft/sample.epub) | EPUB | Заглушки глав | — |
