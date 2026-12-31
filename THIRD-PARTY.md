# Third-party files

The code of this project is under the MIT license (see [`LICENSE`](LICENSE)).
This repository also contains files from other projects. They keep their own licenses.

| Files | Project and version | License | License text |
|-------|---------------------|---------|--------------|
| `com.kk.pde.ds.webconsole.terminal/res/xterm.js`, `res/xterm.css` | xterm.js 6.0.0 | MIT | [`res/LICENSE-xterm.txt`](com.kk.pde.ds.webconsole.terminal/res/LICENSE-xterm.txt) |
| `com.kk.pde.ds.webconsole.terminal/res/` (search add-on) | @xterm/addon-search 0.16.0 | MIT | [`res/LICENSE-addon-search.txt`](com.kk.pde.ds.webconsole.terminal/res/LICENSE-addon-search.txt) |
| `com.kk.pde.ds.webconsole.terminal/res/` (fit add-on) | @xterm/addon-fit 0.11.0 | MIT | [`res/LICENSE-addon-fit.txt`](com.kk.pde.ds.webconsole.terminal/res/LICENSE-addon-fit.txt) |
| `com.kk.pde.ds.chatbot/lib/commonmark-0.21.0.jar`, `lib/commonmark-ext-gfm-tables-0.21.0.jar` | commonmark-java 0.21.0 | BSD-2-Clause | `META-INF/LICENSE.txt` in each jar |
| `tools/doccheck/ste-lint.py` | The linter of the `asd-ste100` skill | MIT | [`tools/doccheck/LICENSE-ste-lint`](tools/doccheck/LICENSE-ste-lint) |

`com.kk.pde.ds.webconsole.terminal/res/VERSIONS.txt` gives the source and the SHA-256 of each xterm.js file.
`distribution/sbom/library-identities.json` also contains the version and the SHA-256. When you update a file, change both
([`docs/sbom.md`](docs/sbom.md#the-library-identity-file)).

## Bundles in the build output

The build downloads more libraries from Maven Central, for example Equinox, Felix, Jetty, PDFBox, ECF
and Logback. The repository does not contain them. The product archives and the fat JAR contain them,
each as its own jar with its own license files. This file does not list those licenses.
Some of these jars contain more libraries. For example, the Felix HTTP bundle contains Jetty.
`distribution/sbom/library-identities.json` lists these hidden libraries and their licenses.
