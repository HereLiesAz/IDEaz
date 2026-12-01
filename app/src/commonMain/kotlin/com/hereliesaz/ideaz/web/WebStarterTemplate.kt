package com.hereliesaz.ideaz.web

/**
 * The no-build web starter the browser build writes into a new project.
 *
 * Same shape as the `HereLiesAz/ideaz-web` template (vanilla HTML/CSS/JS, no
 * build step), so it previews straight from storage. The React starter in
 * `templates/react` needs the in-app transpiling runtime, which the browser
 * build does not ship, so it is not offered here.
 */
object WebStarterTemplate {
    fun files(projectName: String): Map<String, String> {
        val title = projectName.replace("<", "").replace(">", "").replace("&", "")
        return linkedMapOf(
            "index.html" to """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>$title</title>
                  <link rel="stylesheet" href="style.css">
                </head>
                <body>
                  <main>
                    <h1 id="title">$title</h1>
                    <p>Edit <code>index.html</code>, <code>style.css</code> or <code>main.js</code> in IDEaz.</p>
                    <button id="count">Clicked 0 times</button>
                  </main>
                  <script src="main.js"></script>
                </body>
                </html>
            """.trimIndent() + "\n",
            "style.css" to """
                :root { color-scheme: dark; }
                body { margin: 0; font-family: system-ui, sans-serif; background: #111; color: #eee; }
                main { max-width: 40rem; margin: 3rem auto; padding: 0 1rem; }
                button { font: inherit; padding: .5rem 1rem; background: #eee; color: #111; border: 0; }
            """.trimIndent() + "\n",
            "main.js" to """
                let n = 0;
                const b = document.getElementById('count');
                b.addEventListener('click', () => { n += 1; b.textContent = 'Clicked ' + n + ' times'; });
            """.trimIndent() + "\n",
            "README.md" to "# $title\n\nA no-build web project created in IDEaz.\n",
        )
    }
}
