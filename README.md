## ENG

# ClipAero — a local clipboard history tool for Windows

Requirements:
- Windows 7 or later
- Java 8 JDK (requires Java 8 or a compatible newer version to run)

Getting started:
1. Install the JDK if the `javac` command is not available.
2. Keep all program files in the same folder, including `clipaero-hotkey.ps1`.
3. Run `start-clipaero.bat`.
4. If the build process fails, check `build\compile-error.txt`.

While the application is running, it monitors the clipboard approximately every 0.8 seconds.
It supports plain text and images. Select an entry to view it,
click "Copy" to return it to the clipboard, or "Delete" to remove it.
The Delete key removes the selected entry. "Clear All" deletes the entire history.

The application intercepts the Win+V key combination to display its window and minimizes to the notification area when the close button is clicked. To exit, select the ClipAero icon in the notification area and choose "Exit." Keep the application running for the hotkey to function; the Win+V interception only works while ClipAero is active.

Current history files are stored in the Windows system temporary folder (%TEMP%\ClipAero). These files are deleted when the application is closed normally, and any remnants from a previous session are cleared upon the next launch. In the event of an unexpected PC shutdown, Windows does not guarantee the immediate deletion of these temporary files; they will be removed the next time ClipAero is started. The program does not run in a hidden mode and only collects data while the application is actively running.

## RUS
# ClipAero — локальная история буфера обмена для Windows

Требования:
- Windows 7 или новее
- Java 8 JDK (для запуска нужен Java 8 или совместимая более новая версия)

Запуск:
1. Установите JDK, если команда javac недоступна.
2. Оставьте все файлы программы в одной папке, включая clipaero-hotkey.ps1.
3. Запустите start-clipaero.bat.
4. Если сборка завершится ошибкой, откройте build\compile-error.txt.

Пока запущено приложение, программа проверяет буфер обмена примерно раз в 0,8 секунды.
Поддерживаются обычный текст и изображения. Выберите запись, чтобы посмотреть её,
нажмите «Скопировать», чтобы вернуть её в буфер, или «Удалить» для удаления.
Клавиша Delete удаляет выбранную запись. «Очистить всё» удаляет всю историю.

Приложение перехватывает Win+V, чтобы показать своё окно, и скрывается в область
уведомлений при нажатии кнопки закрытия. Для выхода выберите значок ClipAero в области
уведомлений и нажмите «Выход». Для работы горячей клавиши не закрывайте приложение.
Перехватчик Win+V работает только пока запущен ClipAero.

Файлы текущей истории находятся в системной временной папке Windows
(%TEMP%\ClipAero). Они удаляются при штатном закрытии приложения и при следующем
запуске очищаются остатки предыдущей сессии. При аварийном выключении ПК Windows
не гарантирует немедленное удаление временных файлов; они будут удалены при следующем
запуске ClipAero. Программа не запускается скрытно и собирает данные только пока
запущено приложение.
