# How to Add Tests and Do Tests

This document has four parts:

- Part A tells you how to make a decision about which tests to add.
- Part B tells you how to add the tests to a bundle.
- Part C tells you how to do the tests and read the results.
- Part D tells you which tests the project has and how the two tiers operate.

The text obeys ASD-STE100 (Simplified Technical English). Names of tools, files, commands,
classes and build phases are technical names. The verbs *compile*, *resolve*, *build* and
*mock* are technical verbs.

## Basic Data

A bundle keeps its tests in the folder `src_test/`. The class name selects the tier.

| Tier | Class name | Where the tests operate | Speed |
|------|-----------|-------------------------|-------|
| Tier 1 | `*Test` | A plain JVM. There is no OSGi framework. | Fast |
| Tier 2 | `*IT` | A live Equinox framework that Tycho assembles. | Slow |

Figure 1 shows where the code of a bundle goes during a build.

```mermaid
flowchart LR
    subgraph bundle["Bundle"]
        src["src/<br/>product code"]
        st["src_test/<br/>*Test and *IT classes"]
    end
    src --> jar["Bundle jar<br/>in the product"]
    st --> tc["target/test-classes<br/>not in the product"]
    tc --> t1["Tier 1: *Test<br/>plain JVM"]
    tc --> t2["Tier 2: *IT<br/>Equinox framework"]
```

*Figure 1: Product code and test code in a bundle*

---

## Part A: Make a Decision About Which Tests to Add

### A.1 When to add a test

Add a test in each of these conditions:

- You add new behavior to a bundle.
- You change behavior that has no test.
- You correct a defect. Write the test first. Make sure that the test is unsuccessful
  before the correction and successful after the correction.

Figure 2 shows the sequence for a defect.

```mermaid
flowchart LR
    a["Write the test"] --> b["Do the test.<br/>It is unsuccessful."]
    b --> c["Correct the defect"]
    c --> d["Do the test.<br/>It is successful."]
```

*Figure 2: Test sequence for a defect correction*

### A.2 Select the tier

Answer these questions in sequence. Stop at the first answer "yes".

1. Can you make the object with `new` and call its methods?
   If yes, write a tier 1 test.
2. Is the object a DS component, and do you examine only its state?
   If yes, write a tier 1 test. Call the `@Activate` method directly in the test.
3. Does the object use a different service through a `@Reference` field?
   If yes, write a tier 1 test. Use Mockito to mock the service.
4. Must the test show bundle resolution, component activation, DS injection, or service
   properties?
   If yes, write a tier 2 test.

If the answer to each question is "no", a test is not necessary.

Figure 3 shows the same questions as a diagram.

```mermaid
flowchart TD
    q1{"1. Can you make the object<br/>with new?"}
    q2{"2. Is it a DS component, and do you<br/>examine only its state?"}
    q3{"3. Does it use a service through<br/>a @Reference field?"}
    q4{"4. Must the test show resolution, activation,<br/>injection or service properties?"}
    t1a["Tier 1 test"]
    t1b["Tier 1 test.<br/>Call @Activate directly."]
    t1c["Tier 1 test.<br/>Mock the service."]
    t2["Tier 2 test"]
    none["A test is not necessary"]
    q1 -->|Yes| t1a
    q1 -->|No| q2
    q2 -->|Yes| t1b
    q2 -->|No| q3
    q3 -->|Yes| t1c
    q3 -->|No| q4
    q4 -->|Yes| t2
    q4 -->|No| none
```

*Figure 3: Selection of the tier*

**Note:** Most tests are tier 1 tests. A tier 2 test starts a framework and uses more time.
Do not write a tier 2 test for behavior that a tier 1 test can show.

### A.3 Select the type of test

Find the type of your code in this table. Then read the model class before you write the
test.

| Your code | Tests to write | Tier | Model class |
|-----------|----------------|------|-------------|
| A method that calculates a result | The usual input first. Then the limits: zero, one, the maximum, incorrect input. | 1 | `DockLayoutTest` |
| A parser or a formatter | A round trip. Special characters. Incorrect input. Input that an attacker makes. | 1 | `JsonTest` |
| A value object that goes to a different JVM | `equals` and `hashCode`. A `Serializable` round trip. | 1 | `SpikeValueObjectsTest` |
| A DS component that has state | Call `@Activate` in `@BeforeEach`. Then examine the state. | 1 | `CatalogServiceImplTest` |
| A component that calls a different service | Mock the service. Examine the result and the calls. Make the service throw an exception. | 1 | `GreetHealthCheckTest` |
| A component that calls services in a sequence | Use `ArgumentCaptor`, `InOrder` or `spy()`. | 1 | `MasterAppTest` |
| Swing code | Examine the components without a screen. Do not examine how the window looks. | 1 | `MasterAppTest` |
| A component that SCR must register as a service | The bundle is active. SCR registers the service. DS supplies the reference. | 2 | `GreetServiceIT` |
| A service that must have specified properties | SCR calls `@Activate`. The service has the properties. | 2 | `CatalogServiceIT` |

The smallest test in the project is `GreetTest`. Read it first if JUnit 5 is new to you.

### A.4 Tests that are not necessary

Do not write these tests:

- A test for a method that only gets or sets a field.
- A test for the behavior of a library or of the OSGi framework.
- A tier 2 test for a bundle that contains only an API. Such a bundle registers no service.
- A tier 2 test that uses only `new`. Write a tier 1 test.
- A second test that examines the same behavior as a test that you have.

### A.5 How many tests to write

For each behavior, write these tests:

1. One test for the usual condition.
2. One test for each limit of the input.
3. One test for each error that the code must find.

Write one behavior in each test method. Give the method a name that tells the behavior, for
example `scrRegistersIGreet`.

---

## Part B: Add the Tests

Figure 4 shows which procedures of this part to do.

```mermaid
flowchart TD
    b1["B.1 steps 1 thru 4:<br/>folder, .classpath entry,<br/>JUnit dependency, surefire plugin"]
    m{"Do you mock<br/>a service?"}
    b2["B.2: add Mockito"]
    k{"Is the test<br/>a tier 2 test?"}
    b3["B.3 steps 2 thru 4:<br/>OSGi dependency, tycho-surefire plugin,<br/>target-platform-configuration block"]
    w1["Write the *Test class"]
    w2["Write the *IT class"]
    c["C.3: do the tests of the bundle"]
    b1 --> m
    m -->|Yes| b2
    m -->|No| k
    b2 --> k
    k -->|No| w1
    k -->|Yes| b3
    b3 --> w2
    w1 --> c
    w2 --> c
```

*Figure 4: Procedures to add a test*

### B.1 Add a tier 1 test to a bundle

Do steps 1 thru 4 only one time for each bundle.

1. Make the folder `src_test/` in the bundle.
2. Add this entry to the file `.classpath` of the bundle, before the entry
   `kind="output"`:

   ```xml
   <classpathentry kind="src" output="bin_test" path="src_test">
       <attributes>
           <attribute name="test" value="true"/>
       </attributes>
   </classpathentry>
   ```

3. Add the test dependencies to the `pom.xml` of the bundle. Do not write versions. The
   parent `pom.xml` controls the versions.

   ```xml
   <dependencies>
       <dependency>
           <groupId>org.junit.jupiter</groupId>
           <artifactId>junit-jupiter</artifactId>
       </dependency>
   </dependencies>
   ```

4. Add `maven-surefire-plugin` to the `pom.xml` of the bundle:

   ```xml
   <build>
       <plugins>
           <plugin>
               <groupId>org.apache.maven.plugins</groupId>
               <artifactId>maven-surefire-plugin</artifactId>
           </plugin>
       </plugins>
   </build>
   ```

5. Make a class with the suffix `Test` in `src_test/`. Use the same package as the class
   that you examine.

   ```java
   package com.kk.pde.ds.imp;

   import static org.junit.jupiter.api.Assertions.assertEquals;

   import org.junit.jupiter.api.Test;

   public class GreetTest {

       @Test
       void greetingReturnsHelloWorld() {
           assertEquals("Hello world!", new Greet().greeting());
       }
   }
   ```

6. Do the tests of the bundle (refer to paragraph C.3).

**Note:** The file `com.kk.pde.ds.mcp.api/pom.xml` is a complete example of a tier 1
bundle.

### B.2 Add Mockito to a tier 1 test

1. Add these dependencies to the `pom.xml` of the bundle, without versions:

   - `org.junit.platform:junit-platform-launcher`
   - `org.mockito:mockito-core`
   - `org.mockito:mockito-junit-jupiter`
   - `net.bytebuddy:byte-buddy`
   - `net.bytebuddy:byte-buddy-agent`

2. Put `@ExtendWith(MockitoExtension.class)` on the test class.
3. Put `@Mock` on a field for each service that you mock.
4. Put `@InjectMocks` on a field for the object that you examine.

**Note:** `@InjectMocks` also sets a private `@Reference` field. Refer to
`GreetHealthCheckTest`.

### B.3 Add a tier 2 test to a bundle

Do this procedure only if paragraph A.2 gives the answer "tier 2".

1. Do steps 1 thru 4 of paragraph B.1.
2. Add these dependencies to the `pom.xml`, without versions:

   - `org.junit.platform:junit-platform-launcher`
   - `org.junit.platform:junit-platform-suite-api`
   - `org.junit.platform:junit-platform-suite-engine`
   - `org.osgi:org.osgi.framework`

3. Add `tycho-surefire-plugin` to the `<build><plugins>` section of the `pom.xml`:

   ```xml
   <plugin>
       <groupId>org.eclipse.tycho</groupId>
       <artifactId>tycho-surefire-plugin</artifactId>
   </plugin>
   ```

4. Copy the `target-platform-configuration` block from `com.kk.pde.ds.imp/pom.xml` into
   the same section.
5. Make a class with the suffix `IT` in `src_test/`:

   ```java
   package com.kk.pde.ds.imp;

   import static org.junit.jupiter.api.Assertions.assertEquals;
   import static org.junit.jupiter.api.Assertions.assertNotNull;

   import org.junit.jupiter.api.Test;
   import org.osgi.framework.Bundle;
   import org.osgi.framework.BundleContext;
   import org.osgi.framework.FrameworkUtil;
   import org.osgi.framework.ServiceReference;

   import com.kk.pde.ds.api.IGreet;

   public class GreetServiceIT {

       private final BundleContext context = FrameworkUtil.getBundle(Greet.class).getBundleContext();

       @Test
       void bundleIsActive() {
           assertEquals(Bundle.ACTIVE, FrameworkUtil.getBundle(Greet.class).getState());
       }

       @Test
       void scrRegistersIGreet() {
           ServiceReference<IGreet> ref = context.getServiceReference(IGreet.class);
           assertNotNull(ref, "IGreet was not registered");
       }
   }
   ```

6. Do the tests of the bundle (refer to paragraph C.3).

**Note:** The OSGi manifest of the Jupiter engine requires the launcher capability.
Without `junit-platform-launcher`, tier 2 cannot resolve. Tier 1 does not need it.

**Note:** The Tycho 5 JUnit provider imports the JUnit suite packages. Without
`junit-platform-suite-api` and `junit-platform-suite-engine`, tier 2 cannot resolve.

**Note:** The parent pom sets `importAdditionalPackagesOptional` to `true` on
`tycho-surefire-plugin`. Tycho builds one test fragment from all of `src_test/`. The tier 1
classes in it import Mockito. Mockito is not in the Equinox runtime. Tycho 5 makes these
imports mandatory if the flag is not set. Without the flag, the fragment stays `INSTALLED`.
Then the run reports `No tests found`.
A missing package then shows at run time as `NoClassDefFoundError`, not at resolve time.

**Note:** The block in step 4 does two things. It stops the check of the Java version of
the bundle. It also adds Felix SCR to the framework. If SCR is not there, no DS component
starts.

### B.4 Rules for all tests

- Do not put tests in `src/test/java`. The folder is in the source root `src/`, and Tycho
  compiles the tests into the bundle.
- Do not add the folder `src_test/` to `build.properties`.
- Do not add a test library to the target platform or to a manifest.
- Do not add a test library to `feature.xml` or to a product file.
- Do not use Mockito in a tier 2 class. Mockito is not in the Equinox framework.
- If the test makes Swing components, add `<argLine>-Djava.awt.headless=true</argLine>` to
  the configuration of the two plugins. Refer to `com.kk.pde.ds.spike.master/pom.xml`. The bundles `app`, `chatbot` and
  `spike.detail` also have this setting.

### B.5 Make sure that no test library ships

Do this procedure after a full build (paragraph C.1).

1. Make sure that `distribution/target/products/**` and
   `distribution/target/repository/plugins/` contain no `org.mockito.*`,
   `net.bytebuddy.*`, `org.objenesis` or `junit-*` bundle.
2. Enter `unzip -l <bundle jar>` for each bundle that has tests.
3. Make sure that the list contains no `*Test.class` and no `*IT.class` file.

If a test file or a test library is in the product, do one of these corrections:

- Remove the test folder from `build.properties`.
- Give the test dependency the scope `test`.

---

## Part C: Do the Tests

Do all commands in the project root.

Use the Maven Wrapper `./mvnw` (on Windows, `mvnw.cmd` in `cmd.exe` or `.\mvnw.cmd` in
PowerShell). On Maven 3.10, the build of this repository stops at once, and the error names the wrapper. The wrapper pins Maven 3.9.16, the version that CI uses. CI uses `./mvnw` with the same goals.

**Note:** The build needs JDK 21 or later, because Tycho 5 runs on Java 21. CI uses Temurin 21. To get the same result as
CI on macOS, put `JAVA_HOME=$(/usr/libexec/java_home -v 21)` before the command.

Figure 5 shows the build phases and the tier that each phase does. The command `./mvnw test`
stops after the phase `test`. The command `./mvnw verify` does all phases.

```mermaid
flowchart LR
    c["compile"] --> tc["test-compile"]
    tc --> t["test<br/>Tier 1"]
    t --> p["package"]
    p --> it["integration-test<br/>Tier 2"]
    it --> v["verify"]
```

*Figure 5: Build phases and tiers*

### C.1 Do all bundle tests

1. Enter this command:

   ```bash
   ./mvnw clean verify
   ```

2. Make sure that the last lines show `BUILD SUCCESS`.

This command does tier 1 and tier 2. CI uses the same command.

### C.2 Do only tier 1

1. Enter this command:

   ```bash
   ./mvnw test
   ```

This command does not start Equinox.

### C.3 Do the tests of one bundle

1. Find the bundles that the bundle uses through its manifest.
2. Enter the command with the target module, those bundles, and the bundle:

   ```bash
   ./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp
   ./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.mcp.api
   ./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.spike.api,com.kk.pde.ds.spike.master
   ```

**Caution:** Do not use `-pl <module> -am`. Maven cannot read OSGi manifest dependencies.
The option `-am` builds only the parent, and the build stops.

### C.4 Do one tier 1 class or one tier 1 method

1. Use the property `-Dtest` with the phase `test`:

   ```bash
   ./mvnw test -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dtest=GreetHealthCheckTest
   ./mvnw test -pl com.kk.pde.ds.target,com.kk.pde.ds.spike.api,com.kk.pde.ds.spike.master -Dtest='MasterAppTest#spyRunsTheRealServiceAndRecordsCalls'
   ```

2. If the value contains `#`, put the value between quotation marks.

**Windows `cmd.exe`:** Use `mvnw.cmd` with the same arguments. Use double quotation marks
for a value that contains `#`. `cmd.exe` does not remove single quotation marks, so Maven
finds no test.

```cmd
mvnw.cmd test -pl com.kk.pde.ds.target,com.kk.pde.ds.spike.api,com.kk.pde.ds.spike.master -Dtest="MasterAppTest#spyRunsTheRealServiceAndRecordsCalls"
```

**Windows PowerShell:** Use `.\mvnw.cmd`. Put each `-D` argument in double quotation marks.
PowerShell cuts an argument such as `-Dit.test=GreetServiceIT` at the period, and Maven
stops with `Unknown lifecycle phase ".test=GreetServiceIT"`.

```powershell
.\mvnw.cmd test -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp "-Dtest=GreetHealthCheckTest"
.\mvnw.cmd test -pl com.kk.pde.ds.target,com.kk.pde.ds.spike.api,com.kk.pde.ds.spike.master "-Dtest=MasterAppTest#spyRunsTheRealServiceAndRecordsCalls"
.\mvnw.cmd verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp "-Dit.test=GreetServiceIT"
```

**Note:** Tier 1 uses `-Dtest` and tier 2 uses `-Dit.test`. The two properties are
different on purpose. If the two plugins read the same property, a `*Test` class can go
into Equinox, where Mockito is not available. Or an `*IT` class can go into the plain
JVM, where there is no framework.

### C.5 Do one tier 2 class

1. Use the property `-Dit.test` with the phase `verify`:

   ```bash
   ./mvnw verify -pl com.kk.pde.ds.target,com.kk.pde.ds.api,com.kk.pde.ds.imp -Dit.test=GreetServiceIT
   ```

Tier 1 also operates during this command. For Windows, refer to the notes in paragraph C.4.

### C.6 Do the tests of the tools and of the fat JAR

The tools `tools/pde2tycho` and `tools/sbom` and the fat JAR (`fatjar`) are not a part of the Tycho reactor. The command in
paragraph C.1 does not do their tests. The tests of the fat JAR use the framework of the built product, so do the
command in paragraph C.1 first.

1. Enter these commands:

   ```bash
   ./mvnw -f fatjar clean package
   ./mvnw -f tools/pde2tycho verify
   ./mvnw -f tools/sbom verify
   ```

For the contents of the fat JAR tests, refer to [fat-jar.md](fat-jar.md#tests).

The last command does not do the tests of the class `FolderProductTest`. They need a small product that is a different build.
Two of them also need the real scanner and the fault data.
For the commands, refer to [sbom.md](sbom.md#the-small-test-product). In CI, the job `sbom` does them.

CI runs these commands in this sequence:

1. `./mvnw --batch-mode --no-transfer-progress clean verify`
2. `./mvnw --batch-mode --no-transfer-progress -f fatjar clean package`
3. `./mvnw --batch-mode --no-transfer-progress -f tools/pde2tycho verify`
4. `./mvnw --batch-mode --no-transfer-progress -f tools/sbom verify`

### C.7 Do the tests of the page scripts

The line editor and the settings rules (theme and font) of the Terminal page are JavaScript. The rules of the SBOM page are
also JavaScript. Their tests are not a part of
the Maven build. They are not in tier 1 or tier 2. They need Node and no packages. CI uses Node 22.

1. Enter these commands:

   ```bash
   node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js
   node --test tools/sbom/src/test/js/sbom-page.test.js
   ```

2. Make sure that the exit code is 0 and that the result shows `fail 0`, for each command.

CI does the same commands in the `build` job. For the contents of the tests, refer to
[webconsole-terminal.md](webconsole-terminal.md#tests-of-the-line-editor-and-the-settings) and
[sbom.md](sbom.md#tests-and-ci).

### C.8 Read the results

The console shows one line for each class and one line for each tier:

```
Tests run: N, Failures: 0, Errors: 0, Skipped: 0
```

Use these lines to find the result. Do not look for the word `ERROR` in the log.

| Tier | Report folder |
|------|---------------|
| Tier 1 | `<bundle>/target/surefire-reports/` |
| Tier 2 | `<bundle>/target/failsafe-reports/` |

Tycho uses the failsafe folder layout for tier 2. Each class gets one `*.txt` summary and
one `TEST-*.xml` file.

**Note:** `GreetHealthCheckTest` has a `@Nested` class, `WithAnnotations`. Its `*.txt`
summary shows `Tests run: 0`, but `TEST-com.kk.pde.ds.imp.GreetHealthCheckTest.xml`
contains the 6 test cases. Use the total for the bundle. For tier 1 of `imp`, the total is 7.

These lines in the log are normal:

- `Mockito is currently self-attaching`. Mockito attaches a Java agent.
- `The digest algorithms (sha-1) ... have severely compromised security`. Tycho 5 prints
  this warning one time for each target bundle.
- Five stack traces that two tests cause on purpose. `McpToolRegistryTest` calls a tool that
  throws an exception (`disk full` and `UnsupportedOperationException`). `IngestDocumentsToolTest`
  ingests files that the fake parser cannot read (`the file is damaged`).

Three tests in `GreetHealthCheckTest` cause the error `Greet Service Health Check failed`
on purpose. The file `com.kk.pde.ds.imp/src_test/logback-test.xml` stops this error in the
log. The file is in `src_test/`, thus it is not in the bundle jar.

### C.9 Fault isolation

| Symptom | Cause | Correction |
|---------|-------|------------|
| `requires osgi.bundle ... but it could not be found` after `-pl <module> -am` | Maven cannot read OSGi manifest dependencies. | List the target module and the necessary bundles in `-pl` (refer to paragraph C.3). |
| The new tests do not start. | The class name has no suffix `Test` or `IT`, or the `pom.xml` does not list the plugin. | Correct the class name. Do steps 3 and 4 of paragraph B.1. |
| `Access restriction: The type ... is not accessible` in a test class | Tycho applies the OSGi import rules to test code. A test can use only the packages that the bundle imports. | Use a different class, or make the bundle import the package. |
| `cannot be resolved` after a test compile that failed before, and the code is correct | The output of the earlier build is still there. | Build again with `clean`. |
| The compiler cannot find JUnit classes. | The `pom.xml` of the bundle has no test dependency. | Do step 3 of paragraph B.1. |
| A tier 1 test cannot get a bundle or a `BundleContext`. | Tier 1 has no OSGi framework. | Change the suffix of the class to `IT`. Do paragraph B.3. |
| A tier 2 test finds no service. | Felix SCR is not in the framework. | Do step 4 of paragraph B.3. |
| A tier 2 test cannot find Mockito classes. | Mockito is not in the Equinox framework. | Move the test to a `*Test` class. |
| `NoClassDefFoundError` in a `*IT` class | The parent pom makes the extra imports of the test fragment optional (`importAdditionalPackagesOptional`), so the build resolves without the package. Tycho 4 behaved the same. | Make the host bundle import the package, or add the bundle with an `extraRequirement`. If the class is from Mockito, move the test to a `*Test` class. |
| `You requested to install 'java.package; org.junit.platform.suite.api [1.0.0,2.0.0)' but it could not be found` | The Tycho 5 JUnit provider imports the JUnit suite packages. | Add `junit-platform-suite-api` and `junit-platform-suite-engine` as test dependencies of the bundle. |
| A window opens during the tests. | The JVM has a screen. | Add the `argLine` in paragraph B.4. |
| The local result is different from the CI result. | The command `mvn` of Homebrew uses its own JDK when `JAVA_HOME` is not set. | Set `JAVA_HOME` to JDK 21 before the command. |
| Test classes are in a bundle jar. | The tests are in `src/`, or `src_test/` is in `build.properties`. | Move the tests to `src_test/` and remove the entry. |

---

## Part D: The Tests of This Project

### D.1 Test classes

The project contains forty-five tier 1 classes and four tier 2 classes. The total test count is in
[build.md, Statistics](build.md#statistics). The table gives the count of each class. The Javadoc of each class is a short lesson about one test idea.

| Bundle | Class | Tier | Tests | What the class teaches |
|--------|-------|------|-------|------------------------|
| `com.kk.pde.ds.imp` | `GreetTest` | 1 | 1 | **Start here.** The smallest unit test: Arrange, Act, Assert. `@Test`. How JUnit 5 finds test methods. Where tests are, and the two tiers. |
| `com.kk.pde.ds.mcp.api` | `JsonTest` | 1 | 17 | The hand-written `Json` parser: round trips, numeric and string IDs, control characters, `\uXXXX` escapes, incorrect input, and protection against JSON-RPC injection. A depth limit against a stack overflow, and integers larger than a `long`. `toStringMap` for tool arguments. |
| `com.kk.pde.ds.spike.master` | `DockLayoutTest` | 1 | 8 | The grid calculation that the two spike JVMs share. The usual input first, then the limits. |
| `com.kk.pde.ds.spike.master` | `SpikeValueObjectsTest` | 1 | 4 | The two contracts of a value object that goes through ECF: `equals`/`hashCode`, and a `Serializable` round trip. |
| `com.kk.pde.ds.mcp.server` | `McpServletTest` | 1 | 11 | A package-private seam: `handle(String)` takes the body and returns the reply, so the JSON-RPC rules need no HTTP server. `ping`, notifications with no reply, error codes, and the type of the `id`. `isError` of a failed tool call, and the protocol error for an unknown tool. One test calls `doPost` with a mock request and response: an unknown charset gives 400. |
| `com.kk.pde.ds.mcp.server` | `McpToolRegistryTest` | 1 | 9 | Call a tool by name, the one operation that all callers use. Each tool is a small lambda. Lookup, a failure, an exception, sources, and a tool that returns `null`. A tool for the old contract throws a `LinkageError`. |
| `com.kk.pde.ds.mcp.server` | `CalculatorToolTest` | 1 | 5 | The output format of a number, and a regression test: `(long) 1e20` is `Long.MAX_VALUE`. Division by zero and an invalid argument are failures. |
| `com.kk.pde.ds.mcp.server` | `SimpleToolsTest` | 1 | 3 | A tool is a plain class, so a test calls `execute` directly. The argument checks of `echo` and `date_time`: examine the text and the failure mark. |
| `com.kk.pde.ds.openrouter` | `ModelEndpointTest` | 1 | 26 | The real HTTP code against a small local server (`LocalModelEndpoint`). The request headers. The reason and the text of each failure: an error status, no body, an incomplete answer, no connection, a server that does not use HTTP. The check of an OpenRouter key with a different address for OpenRouter. A regression test: the error text of Java contained the API key. The test also reads the log lines. |
| `com.kk.pde.ds.openrouter` | `ModelEndpointSettingsTest` | 1 | 9 | A value with four sources, and the sequence of them. Java cannot set an environment variable of its own process, so a package-private constructor takes the variables as a map. A false proxy makes sure that no request goes to OpenRouter. |
| `com.kk.pde.ds.openrouter` | `SavedSettingsTest` | 1 | 13 | A settings file in a `@TempDir`: missing, not readable, with other lines. A write must not replace a file that it cannot read. Two threads: a read during a write must see a complete file. A write replaces the file in one step and keeps its permissions. A test for one operating system: the report shows it as skipped on the other. |
| `com.kk.pde.ds.mcp.llm` | `OpenRouterAgentTest` | 1 | 26 | A loop that calls a remote model, with no network. A small local server gives the scripted answers, and a settings file in a `@TempDir` gives its address. So the real HTTP code runs. Tool calls, failed tool calls, sources, early stops, failures of the endpoint and the step limit. The model of the request, a saved setting that changes between two requests, and a chat with no key. A tool must not run when its arguments are not valid JSON (`@ParameterizedTest`). A regression test: a line in a document that looks like a citation became a source. |
| `com.kk.pde.ds.mcp.llm` | `ConversationTest` | 1 | 12 | Examine the state of an object that does not show it: the next request to the local server contains all messages. A regression test: after a failed turn, the next request had two user messages in sequence. An exception and an `Error` in a turn. Two threads and two latches: a second turn and a clear during a turn. |
| `com.kk.pde.ds.mcp.llm` | `LlmChatServletTest` | 1 | 12 | The status and the full body of each response of `/llm/chat`. The responses are for an answer, a failed turn, an incorrect request and a fault in the code. Only the request and the response of the servlet are mocks. The mock response encodes the text as the container does, so a wrong charset shows. The agent and the HTTP code are real. |
| `com.kk.pde.ds.rag` | `SlidingWindowChunkerTest` | 1 | 5 | A component that reads system properties in `@Activate`: call `activate()` with no property set to get the defaults. A regression test: a long paragraph was repeated in full as overlap. |
| `com.kk.pde.ds.rag` | `InMemoryVectorStoreTest` | 1 | 4 | A plain class behind a service interface: cosine ranking, `topK`, other vector sizes, and `replaceSource` for one document only. The store refuses a batch with a missing vector. |
| `com.kk.pde.ds.rag` | `DocumentIngestionServiceImplTest` | 1 | 8 | Wire a DS component by hand: real stages and fakes (`Fakes`: word-count embeddings, a text parser). `@TempDir` folders. Regression tests: two `README.md` files in two folders, and `@Deactivate` that must stop the startup thread. A file that has no text now, and an ingest that is interrupted. |
| `com.kk.pde.ds.rag` | `MultiFormatDocumentParserTest` | 1 | 10 | Test files that the test makes itself: HTML, a `.docx` and `.pptx` zip, and PDFs made from COS objects. The bundle imports no font package, and Tycho applies the import rules to tests too. A fake OCR engine. Regression tests for an emoji entity, short page text, the size limits, the pixel limit and a form that lists itself. |
| `com.kk.pde.ds.rag` | `OpenAiEmbeddingClientTest` | 1 | 9 | A client of a remote API, tested at the address of the API. A small local server (`LocalModelEndpoint`) records the request and gives the answer. The request, the sequence of the vectors, and an answer that is not usable. A local server with no key. A setting that the user saves between two requests, and one that the user saves between two batches of one file. |
| `com.kk.pde.ds.rag` | `EmbeddingFailureTest` | 1 | 11 | What the user sees when the model endpoint fails: both tools on the real service, store and HTTP code. A regression test: a failed search said "No relevant passages found". An ingest stops, or continues after HTTP 400 and 413 (`@ParameterizedTest`). The store gets a complete file or nothing. Stored passages that do not fit the embedding model. |
| `com.kk.pde.ds.rag` | `DocumentSearchToolTest` | 1 | 20 | An `IMcpTool` through `execute(Map)`. The limits of `top_k`, and values that are not an integer (`@ParameterizedTest`). The score in a German locale (`0,873`), and the sources. "Nothing found" is not a failure. |
| `com.kk.pde.ds.rag` | `IngestDocumentsToolTest` | 1 | 12 | A tool on the real ingestion service, with a fake parser that cannot read some files. Which ingests are failures. Files and folders with no access: the test removes the permissions on macOS, or adds an entry to the access control list on Windows. |
| `com.kk.pde.ds.chatbot` | `MarkdownStylerTest` | 1 | 3 | Swing text attributes with no screen: the parse returns plain segments. A regression test for an image that showed `[null]`. |
| `com.kk.pde.ds.mcp.server` | `HttpFetchToolTest` | 1 | 7 | A test server on a loopback `ServerSocket`. A regression test for a security change: the tool must not follow a redirect. An HTTP 404 is a result, but no answer is a failure. An answer that is not HTTP is no answer. |
| `com.kk.pde.ds.chatbot` | `ChatPanelTest` | 1 | 3 | A Swing component with no window and no screen: read the text and the color from its document, on the EDT. A failed turn looks different from an answer, and the message of the user stays visible. |
| `com.kk.pde.ds.chatbot` | `ChatConfigTest` | 1 | 17 | Settings with several sources (file, `-D`, environment, default). The difference between the saved value and the effective value, and between the session model and the saved model. Regression tests for two real bugs in the Settings dialog. It saved a key from the environment, and it saved a model that the user only selected in the list. A write that fails, a file that is not readable, and saves on two threads. `@TempDir`, and how to restore system properties after a test. |
| `com.kk.pde.ds.chatbot` | `ChatServiceTest` | 1 | 1 | The model that a turn of the window uses. Only the request shows it, so a socket on this computer is the model endpoint. The agent, the conversation and the settings are real. |
| `com.kk.pde.ds.chatbot` | `ModelSelectorTest` | 1 | 7 | A combo box with no window and no screen: the text in it must be the model that the next turn uses. Real settings in a `@TempDir`. A new list from the endpoint is not a selection of the user. With no window, no component gets the focus, so the test calls the listeners. |
| `com.kk.pde.ds.chatbot` | `ModelFetcherTest` | 1 | 5 | The text of a window without a window: the result has the text, and the window only shows it. A local server that gives one answer. A regression test: a refused key, no connection and an empty list had the same text. |
| `com.kk.pde.ds.spike.master` | `CatalogServiceImplTest` | 1 | 10 | The state of a DS component. The test calls the `@Activate` method directly from `@BeforeEach`. |
| `com.kk.pde.ds.imp` | `GreetHealthCheckTest` | 1 | 6 | **Mockito, part 1.** Why a test needs a test double. A hand-written double and `mock()`. `doThrow(...).when(mock).greet()` for a `void` method. `verify`, `times(1)` and `verifyNoMoreInteractions`. `@ExtendWith(MockitoExtension.class)`, `@Mock`, and `@InjectMocks` into a private `@Reference` field. |
| `com.kk.pde.ds.spike.master` | `MasterAppTest` | 1 | 7 | **Mockito, part 2.** `when(...).thenReturn(...)`, `ArgumentCaptor`, `InOrder`, `spy()` and its two problems. Swing code without a screen, with `SwingUtilities.invokeAndWait`. |
| `com.kk.pde.ds.rest` | `GreetServletTest` | 1 | 4 | A servlet with a mock request, response and service. The replies to a POST: the echo, a body above the limit, an unknown charset and a failure of the service. |
| `com.kk.pde.ds.app` | `AppTest` | 1 | 3 | The lifecycle of a Swing component with no screen. SCR calls `stop()` on its thread, and the windows open later on the EDT. A latch blocks the EDT to make that order happen every time. Regression tests: windows that stayed open, and `HeadlessException` in a headless run. |
| `com.kk.pde.ds.spike.detail` | `DetailAppTest` | 1 | 2 | A test double with no library: `java.lang.reflect.Proxy`. Regression tests: the poll timer started after `stop()`, and a slow host got a queue of calls. |
| `com.kk.pde.ds.mcp.client` | `McpClientTest` | 1 | 2 | A loopback server that answers HTTP 500. Regression tests: the error body was lost, and the client thread ran after `stop()`. |
| `com.kk.pde.ds.webconsole.terminal` | `OutputHubTest` | 1 | 9 | A bounded ring buffer: sequence numbers, continue after a number, lines that are gone, only the new lines from a full buffer. The count of lines that are gone does not count the end markers of commands. |
| `com.kk.pde.ds.webconsole.terminal` | `LineAssemblerTest` | 1 | 6 | Bytes to lines: decoding, line ends and a partial line. |
| `com.kk.pde.ds.webconsole.terminal` | `StdCaptureTest` | 1 | 9 | A tee on `System.out` and `System.err`: write to both targets, put the streams back, and do not replace a foreign stream. |
| `com.kk.pde.ds.webconsole.terminal` | `TextSanitizerTest` | 1 | 15 | Control characters and escape sequences in output: keep the colors, remove the rest. `plain` also removes the colors, for the export file. |
| `com.kk.pde.ds.webconsole.terminal` | `SseEncoderTest` | 1 | 3 | The text format of Server-Sent Events. |
| `com.kk.pde.ds.webconsole.terminal` | `TokenTest` | 1 | 4 | The random request token and its check. |
| `com.kk.pde.ds.webconsole.terminal` | `ShellTest` | 1 | 12 | The Gogo worker with a mock `CommandSession`: order of commands, echo, the filter on the echo, errors, a result that ends with a line break. |
| `com.kk.pde.ds.webconsole.terminal` | `ActivatorTest` | 1 | 2 | The warning when the bundle starts after the Gogo runtime. |
| `com.kk.pde.ds.webconsole.terminal` | `TerminalPluginTest` | 1 | 25 | The HTTP contract with a mock request and response: the status codes of `exec`, the stream, the export and the static files. `InOrder` shows that the export sets the charset before `getWriter()`. A control character gives 400, and a tab gives 202. A page with no processor is read-only. |
| `com.kk.pde.ds.webconsole.terminal` | `NoGogoTest` | 1 | 1 | An optional import in practice: a child-first class loader refuses the Gogo package, and the plugin still loads, activates, renders the page and answers 503. The page is read-only. |
| `com.kk.pde.ds.webconsole.terminal` | `ShellIT` | 2 | 5 | A real Gogo command in a running framework. The result arrives in the hub. A command that closes the shell or unbinds the processor is not interrupted. A command that blocks after the close is interrupted after the limit. A close from outside ends a waiting close at once. |
| `com.kk.pde.ds.webconsole.terminal` | `TerminalPluginIT` | 2 | 2 | The plugin registers as a servlet service. A `System.out.println` of a different bundle arrives in the hub. The bundle must start before Gogo. |
| `com.kk.pde.ds.imp` | `GreetServiceIT` | 2 | 3 | **In the framework, part 1.** The bundle is ACTIVE. SCR registers `IGreet`, and the service is a `Greet`. Real DS injection supplies the `@Reference` of the health check. |
| `com.kk.pde.ds.spike.master` | `CatalogServiceIT` | 2 | 3 | **In the framework, part 2.** SCR calls `@Activate` (five items). SCR registers `ICatalogService` with the `service.exported.*` properties that the ECF export needs. |

`com.kk.pde.ds.mcp.api`, `com.kk.pde.ds.mcp.server`, `com.kk.pde.ds.openrouter`, `com.kk.pde.ds.mcp.llm`, `com.kk.pde.ds.rag`, `com.kk.pde.ds.chatbot`, `com.kk.pde.ds.rest`, `com.kk.pde.ds.app`, `com.kk.pde.ds.mcp.client` and `com.kk.pde.ds.spike.detail` have no `*IT` class on purpose. `mcp.api`
contains only an API and registers no service, so a framework start can show nothing. `openrouter`
contains plain classes and registers no service. The `mcp.server`
tools, the agent loop and the RAG stages are plain classes with a test seam, a fake or a local server. The
`chatbot` component needs the LLM bundle and a screen, and `ChatConfigTest`, `ChatServiceTest`, `ModelSelectorTest` and `ModelFetcherTest` already test its logic.
The `rest` servlet needs only a mock request and response.
The `app` and `spike.detail` components open windows, and their tests replace the windows or run with no frames.

Read the classes in this sequence:

1. `GreetTest`
2. `JsonTest`, `DockLayoutTest`, `SpikeValueObjectsTest`, `CatalogServiceImplTest`, `ChatConfigTest`, `CalculatorToolTest`, `HttpFetchToolTest` and `MarkdownStylerTest`
3. `McpToolRegistryTest` and `McpServletTest`: a test seam in production code. Then `GreetServletTest`: a servlet with mocks only
4. `DocumentIngestionServiceImplTest`, `IngestDocumentsToolTest` and `MultiFormatDocumentParserTest`: fakes, and test files that the test makes. Then `ModelFetcherTest`, `ModelEndpointTest`, `OpenRouterAgentTest`, `ConversationTest`, `LlmChatServletTest`, `ChatServiceTest`, `OpenAiEmbeddingClientTest` and `EmbeddingFailureTest`: a local server
5. `ChatPanelTest`, `ModelSelectorTest`, `AppTest`, `DetailAppTest` and `McpClientTest`: the lifecycle across the SCR thread and the EDT
6. `GreetHealthCheckTest`
7. `MasterAppTest`
8. `GreetServiceIT`
9. `CatalogServiceIT`
10. The `webconsole.terminal` classes: `OutputHubTest` first, then `ShellTest`, then `TerminalPluginIT`

For the design, read these specifications:

- [2026-09-16-tycho-plugin-test-migration-design.md](superpowers/specs/2026-09-16-tycho-plugin-test-migration-design.md):
  the two-tier layout, with the six items that the spike found.
- [2026-07-28-mockito-osgi-test-mocking-design.md](superpowers/specs/2026-07-28-mockito-osgi-test-mocking-design.md):
  Mockito in the test suites.

### D.2 How the two tiers operate

1. **The test sources are in the bundle.** The bundle keeps its PDE layout
   (`source.. = src/`). The `.classpath` entry has the attribute `test="true"`. Tycho
   reads the attribute and compiles `src_test/` into `target/test-classes` in the phase
   `test-compile`. `build.properties` does not list the folder, so the jar contains no
   test file.
2. **The test libraries are usual Maven dependencies with the scope `test`.** The parent
   `pom.xml` sets the versions. The setting `pomDependencies=consider` in the parent
   `target-platform-configuration` adds them to the target platform of the module. No
   manifest, `feature.xml` or `p2.product` lists them, so they never ship.
3. **Tier 1 is plain Surefire.** The Tycho `eclipse-plugin` lifecycle does not bind
   `maven-surefire-plugin`. Thus the parent `pluginManagement` has a `test` execution. A
   bundle selects it when the bundle lists the plugin. The test JVM has a flat class
   path with the bundle classes and the test dependencies. It has no framework and reads
   no manifest.
4. **Tier 2 is `tycho-surefire:plugin-test`.** For a bundle that lists
   `tycho-surefire-plugin`, Tycho does these steps:
   1. It makes a test fragment from `target/test-classes`. The bundle is the host.
   2. It assembles a temporary Equinox from the target platform. The runtime contains
      the bundle, its requirements, JUnit and the fragment.
   3. It starts the runtime through `org.eclipse.equinox.launcher`. It runs the `*IT`
      classes in it.

   The goal `verify` then stops the build if a test fails. A manifest error or an
   `Import-Package` that does not resolve causes a failure here, also when `javac`
   accepted the code.
5. **The tier 2 runtime needs two settings.** The `target-platform-configuration` block
   of each tier 2 bundle holds them:
   - `resolveWithExecutionEnvironmentConstraints` is `false`. The BREE of the bundle is
     `JavaSE-1.8`, but the Tycho test harness needs `JavaSE-17`.
   - `extraRequirements` adds Felix SCR. The Tycho packaging adds the header
     `Require-Capability: osgi.extender=osgi.component`, and no other bundle in the
     runtime supplies it.

   The parent `tycho-surefire` configuration starts SCR at start level 1, so the
   components activate.
6. **Mockito operates only in tier 1.** Its inline mock maker attaches a Java agent.
   Thus the log shows `Mockito is currently self-attaching`. The parent pins ByteBuddy
   to `1.18.17-jdk5`, because the local JVM can be newer than the CI JVM.
7. **Swing tests operate without a screen.** `com.kk.pde.ds.spike.master` gives
   `-Djava.awt.headless=true` to the JVMs of the two tiers. `MasterAppTest` calls the
   package-private method `buildPanels()`. `MasterApp.start()` has a headless guard.
   Thus no window opens when SCR activates the real component in tier 2.

## Related Documents

| Document | Contents |
|----------|----------|
| [`README.md`](../README.md) | Entry page. Its overview table links to this document. |
| `docs/adding-tests-to-a-tycho-project.md` | How to apply the two tiers to a different Tycho project. |
