#!/usr/bin/env python3
"""Decides what the pull request gate (ci.yml, jobs checks and tests) runs: only the checks whose inputs the change touches.

Usage: scripts/ci/scope.py --base <sha>   the files changed since <sha> (git diff base...HEAD)
       scripts/ci/scope.py --files        the changed file names on stdin, one per line (the self-test uses this)
       scripts/ci/scope.py --full         everything (a push to master)
       --root <dir> reads another tree (the self-test's fixture).

It prints key=value lines for $GITHUB_OUTPUT and one reason per decision on stderr:
  wrapper=true|false     the Gradle wrapper validation (gradle/wrapper/, gradlew)
  guards=<names>         the static guards of run-step.sh whose inputs changed (CI_GUARDS); guards_run=true|false
  selftest=true|false    the guard self-test (scripts/, .github/)
  lean=<files>           the Lean files that changed, or that name or scan a changed file (CI_LEAN_FILES); lean_run=true|false
  deps=true|false        the dependency review (build files, the version catalog, Cargo files, workflows)
  gradle=none|selected|full
  manifest=true|false    the merged-manifest guards (a manifest or a build file)
  gradle_args=<args>     gradle=selected: the compile tasks of the changed modules and of the modules that depend on them, and
                         the test tasks with one --tests per selected class (CI_GRADLE_ARGS)
  fuzz=true|false, fuzz_tests=<classes>   the fuzz seed replays; gradle=selected names the targets (CI_FUZZ_TESTS)
  kani=<modules>         the islands modules whose gate harnesses run when islands-needed.sh says Kani runs (CI_KANI_MODULES);
                         empty means every gate harness
  kani_own=<modules>     the islands modules whose own islands/src/<module>.rs changed (CI_KANI_OWN): their nightly harnesses of
                         at most 240 s run in the gate too (kani-gate.sh extra, #2615, #2616)

The rule: whoever touches a file answers for that file. A Markdown or docs change runs no build, test or proof. A Kotlin or Java
source selects the test classes that name one of its declarations (in its module and the modules that depend on it), through test
helpers and fixtures too. A changed test class selects itself, and a test resource the test classes that name it. Any other module
file (a build file, a resource value, an asset) selects all tests of its module; a drawable, font or icon is compiled only. A Rust
island source selects the tests that name the Kotlin bindings of :core:islands. The pixel tests, androidTest, the benchmarks and the
release source sets belong to nightly.yml. A test that reads files by path names none of their declarations, so a changed file also
selects the tests whose literal paths lead to it, and a changed shipped source the tests that scan the tree from the repository root.
A path that a test builds in another way is not seen. Everything runs
(gradle=full, every guard, every Lean file) for a push, for a change to the gate itself (ci.yml, run-step.sh, this script), and
whenever the answer is in doubt: no base, a failed diff, an empty list or an error here. islands-needed.sh decides whether Kani
runs; a change to islands/src/<module>.rs alone then runs the gate harnesses of that module and of the modules that use it, and
its nightly harnesses of at most 240 s when its own file changed (kani_own). Limit (#2619): a test of another module that reaches a
changed main source only through a caller in another module is not selected; the full suite runs on a master push.
"""
import os
import re
import subprocess
import sys

GUARDS = [  # name, the files it reads
    ("bash-n", r"\.sh$"),
    ("test-network", r"(?i)\.(kt|java)$"),
    ("mnemonics", r""),
    ("cleartext-sources", r"(?i)\.xml$"),
    ("java-sources", r"(?i)\.java$|^scripts/ci/java-sources\.sha256$"),
    ("release-log-identifiers", r"(?i)\.(kt|java)$"),
    ("address-short", r"(?i)\.(kt|java)$"),
    ("vault-entry-callers", r"(?i)\.(kt|java|xml)$"),
    ("unlock-stretch", r"(?i)\.(kt|java)$"),
    ("key-access-callers", r"(?i)\.(kt|java)$"),
    ("chains-dependencies", r"\.gradle\.kts$|^gradle/libs\.versions\.toml$"),
    ("fs-claims", r"^docs/formal-verification/|^islands/|\.(kt|java)$|^README\.md$"),
    ("refusal-echo", r"(?i)\.kt$|^scripts/ci/check-refusal-echo\.sh$"),
    ("brotli", r"^app/src/main/cpp/(brotli/|CMakeLists\.txt$)|^scripts/ci/check-brotli\.sh$"),
    ("workflow-guards", r"^\.github/|^app/src/main/cpp/CMakeLists\.txt$|^(app|lumio)/build\.gradle\.kts$"),
    ("design-index", r"^design/|^scripts/ci/check-design-index\.py$"),
    ("owasp-suppressions", r"^app/owasp-suppressions\.xml$|^gradle/libs\.versions\.toml$|^gradle/verification-metadata\.xml$|^scripts/ci/check-owasp-suppressions\.sh$"),
    ("compose-test-rule", r"(?i)\.(kt|java)$|^scripts/ci/check-compose-test-rule\.sh$"),
    ("dependency-verification", r"^(?!docs/)(?!.*\.md$)"),
]
DOC = re.compile(r"\.md$|^docs/|^changelog\.d/|^signatures/|^LICENSE$|^\.gitignore$|^\.gitattributes$")
GATE = re.compile(r"^\.github/workflows/ci\.yml$|^scripts/ci/(run-step\.sh|scope\.py|selected-tests\.init\.gradle)$")
CI_FILES = re.compile(r"^scripts/|^\.github/")
KANI_ALL = re.compile(r"^islands/|^scripts/ci/(kani-gate|islands-needed)\.sh$")
KANI_NONE = re.compile(r"^islands/lean/|\.md$")
GRADLE_GLOBAL = re.compile(r"^gradle/|^gradlew|^gradle\.properties$|^(settings|build)\.gradle(\.kts)?$|^(build-logic|buildSrc)/|^licenses/")
DEPS = re.compile(r"\.gradle(\.kts)?$|^gradle/|^gradle\.properties$|(^|/)Cargo\.(toml|lock)$|^\.github/workflows/")
WRAPPER = re.compile(r"^gradle/wrapper/|^gradlew")
SOURCE = re.compile(r"(?i)\.(kt|java)$")
TYPE_DECL = re.compile(r"\b(?:class|object|interface|typealias)\s+([A-Z]\w*)")
TOP_DECL = re.compile(r"^(?:(?:public|internal|inline|suspend|const|operator|infix|tailrec|actual|expect|@\w+(?:\([^)]*\))?)\s+)*(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?(\w+)", re.M)
TOP_CLASS = re.compile(r"^(?:(?:internal|private|public|open|abstract)\s+)*class\s+(\w+)", re.M)
TEST_MARK = re.compile(r"@(?:[\w.]+\.)?(?:Test|FuzzTest|ParameterizedTest)\b")
PACKAGE = re.compile(r"^package\s+([\w.]+)", re.M)
WORD = re.compile(r"[A-Za-z_]\w*")
LITERAL = re.compile(r'"([\w./-]{3,})"')
SHIPPED = re.compile(r"(?i)(^|/)src/(?![^/]*test)[^/]+/.*\.(kt|java)$")  # a source of a shipped source set
TREE_ROOT = re.compile(r'File\("\.\."\)|"airvault\.repoRoot"')  # a test that holds the repository root
PATH_LITERAL = re.compile(r'"((?:\.\./|(?:[\w.-]+/)*src/)[\w./-]*)(?=["$])')  # a path out of the module or into a source set, up to a $


def log(text):
    print("scope: " + text, file=sys.stderr)


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


class Tree:
    """The Gradle modules of the tree, their project dependencies and their test sources."""

    def __init__(self, root):
        self.root = root
        paths = re.findall(r'^include\("(:[^"]+)"\)', read(os.path.join(root, "settings.gradle.kts")), re.M)
        if not paths:
            raise ValueError("settings.gradle.kts of %s names no module" % root)
        self.dirs = {path: path[1:].replace(":", "/") for path in paths}
        self.build = {m: read(os.path.join(root, d, "build.gradle.kts")) for m, d in self.dirs.items()}
        self.users = {m: set() for m in self.dirs}  # module -> the modules whose build file names it
        for m, text in self.build.items():
            needs = set(re.findall(r'project\("(:[^"]+)"\)', text))
            if "rootProject.subprojects" in text:  # dependencies picked by a pattern (core/conformance: every signer)
                patterns = re.findall(r'Regex\("([^"]+)"\)', text)
                needs |= {d for d in self.dirs if not patterns or any(re.fullmatch(p, d) for p in patterns)}
            for dep in needs & set(self.dirs):
                if dep != m:
                    self.users[dep].add(m)
        self._files = None
        self._readers = None

    def path_readers(self):
        """The test files that read by path: (module, path, fixture, text, paths from the root that its literals name, holds the root)."""
        if self._readers is None:
            self._readers = []
            for module, path, fixture, text, _ in self.test_files():
                named = {os.path.normpath(os.path.join(self.dirs[module], literal)) for literal in PATH_LITERAL.findall(text)}
                root = bool(TREE_ROOT.search(text))
                if named or root:
                    self._readers.append((module, path, fixture, text, named, root))
        return self._readers

    def main_files(self, modules):
        """Every Kotlin or Java file of the main source sets of the modules: (module, path, text, words)."""
        out = []
        for m in sorted(modules):
            for folder, _, names in os.walk(os.path.join(self.root, self.dirs[m], "src", "main")):
                for leaf in sorted(names):
                    if SOURCE.search(leaf):
                        path = os.path.join(folder, leaf)
                        text = read(path)
                        out.append((m, os.path.relpath(path, self.root), text, set(WORD.findall(text))))
        return out

    def owner(self, path):
        best = None
        for m, d in self.dirs.items():
            if path.startswith(d + "/") and (best is None or len(d) > len(self.dirs[best])):
                best = m
        return best

    def with_users(self, module):
        seen, todo = {module}, [module]
        while todo:
            for user in self.users[todo.pop()]:
                if user not in seen:
                    seen.add(user)
                    todo.append(user)
        return seen

    def android(self, module):
        return bool(re.search(r"com\.android|plugins\.android|^android\s*\{", self.build[module], re.M))

    def has_tests(self, module):
        return os.path.isdir(os.path.join(self.root, self.dirs[module], "src", "test"))

    def test_task(self, module):
        return module + (":testDebugUnitTest" if self.android(module) else ":test")

    def compile_task(self, module):
        if self.android(module):
            return module + (":compileDebugUnitTestKotlin" if self.has_tests(module) else ":compileDebugKotlin")
        return module + (":testClasses" if self.has_tests(module) else ":classes")

    def test_files(self):
        """Every Kotlin or Java file of a unit-test or test-fixture source set: (module, path, fixture, text, words)."""
        if self._files is None:
            self._files = []
            for m, d in self.dirs.items():
                src = os.path.join(self.root, d, "src")
                for name in sorted(os.listdir(src)) if os.path.isdir(src) else []:
                    if not name.startswith("test"):
                        continue
                    for folder, _, names in os.walk(os.path.join(src, name)):
                        for leaf in names:
                            if SOURCE.search(leaf):
                                path = os.path.join(folder, leaf)
                                text = read(path)
                                self._files.append((m, os.path.relpath(path, self.root), name == "testFixtures", text, set(WORD.findall(text))))
        return self._files


def stem(path):
    return os.path.basename(path).rsplit(".", 1)[0]


def declared(tree, path, text):
    """The names a test can use to reach the file: its own name, its types, and its top-level functions and properties unless
    half the test files use the word (a name such as get or text says nothing)."""
    names = {stem(path)} | set(TYPE_DECL.findall(text))
    files = tree.test_files()
    for name in set(TOP_DECL.findall(text)):
        if sum(name in f[4] for f in files) * 2 <= len(files):
            names.add(name)
    return names


def classes(text, path):
    package = PACKAGE.search(text)
    prefix = package.group(1) + "." if package else ""
    names = set(TOP_CLASS.findall(text))
    return {prefix + name for name in ({stem(path)} if stem(path) in names else names | {stem(path)}) if re.fullmatch(r"\w+", name)}


class Selection:
    def __init__(self, tree):
        self.tree = tree
        self.compile = set()
        self.whole = set()
        self.tests = {}  # module -> class names
        self.manifest = False
        self.seen = set()

    def pick(self, module, path, text):
        if TEST_MARK.search(text) and not stem(path).endswith("ScreenshotTest"):  # the gate never runs the pixel tests
            self.tests.setdefault(module, set()).update(classes(text, path))

    def reach(self, names, modules, through=True):
        """Selects the test classes of the modules that name one of the names, also through helpers and fixtures."""
        todo = [(frozenset(names), frozenset(modules))]
        while todo:
            names, modules = todo.pop()
            for module, path, fixture, text, words in self.tree.test_files():
                if module not in modules or path in self.seen or not (words & names):
                    continue
                self.seen.add(path)
                if TEST_MARK.search(text):
                    self.pick(module, path, text)
                elif through:
                    todo.append((frozenset(declared(self.tree, path, text)), frozenset(self.tree.with_users(module) if fixture else {module})))

    def callers(self, path, text, modules):
        """The names of a changed main source and of the main sources of its module that name one of them, followed to the end.
        A test of the module that names only a caller reaches the file through that caller (#2619). Users of the module are not
        followed: a caller in another module would select every test that uses it (565 test classes for CanonicalMsgpack.kt)."""
        names = declared(self.tree, path, text)
        seen, grew = {path}, True
        mains = self.tree.main_files(modules)
        while grew:
            grew = False
            for _, other, other_text, words in mains:
                if other not in seen and words & names:
                    seen.add(other)
                    names |= declared(self.tree, other, other_text)
                    grew = True
        return names

    def named(self, base, modules):
        """Selects the test classes of the modules whose text holds the file name; false when none does."""
        hit = False
        for module, path, _, text, _ in self.tree.test_files():
            if module in modules and base in text and TEST_MARK.search(text):
                self.pick(module, path, text)
                hit = True
        return hit

    def readers(self, path):
        """Selects the tests that read the changed file by its path, which names none of its declarations: a test whose literal path,
        from its module directory, is the file or a directory that holds it, and, for a shipped source, a test that holds the
        repository root and so scans the tree. Also through helpers and fixtures."""
        tree = self.tree
        shipped = SHIPPED.search(path)
        for module, test, fixture, text, named, root in tree.path_readers():
            if not (shipped and root or any(path == p or path.startswith(p + "/") for p in named)):
                continue
            if TEST_MARK.search(text):
                self.pick(module, test, text)
            else:
                self.reach(declared(tree, test, text), tree.with_users(module) if fixture else {module})

    def add(self, path):
        tree = self.tree
        self.readers(path)
        if path.startswith("islands/"):
            if path.startswith("islands/lean/") or re.search(r"^islands/kani-[\w-]+\.txt$", path):
                return
            bindings = os.path.join(tree.root, "core/islands/src/main")
            for folder, _, names in os.walk(bindings):
                for leaf in names:
                    if SOURCE.search(leaf):
                        self.reach(declared(tree, leaf, read(os.path.join(folder, leaf))), tree.with_users(":core:islands"), through=False)
            return
        module = tree.owner(path)
        if module is None or module == ":benchmark":
            return
        rel = path[len(tree.dirs[module]) + 1:].split("/")
        source_set = rel[1] if rel[0] == "src" and len(rel) > 2 else ""
        base = os.path.basename(path)
        text = read(os.path.join(tree.root, path))
        users = tree.with_users(module)
        if base == "AndroidManifest.xml" or base.endswith(".gradle.kts"):
            self.manifest = True
        if source_set.startswith("androidTest") or source_set in ("release", "benchmark") or (source_set and rel[2] == "screenshots"):
            return  # nightly.yml builds these
        if source_set.startswith("test") and source_set != "testFixtures":
            self.compile.add(module)
            if not SOURCE.search(base):
                if not self.named(base, {module}):
                    self.whole.add(module)
            elif TEST_MARK.search(text):
                self.seen.add(path)
                self.pick(module, path, text)
            else:
                self.reach(declared(tree, path, text), {module})
            return
        self.compile |= users
        if source_set and SOURCE.search(base):
            self.reach(declared(tree, path, text), users)
            self.reach(self.callers(path, text, {module}), {module})
        elif len(rel) > 4 and rel[2] == "res" and rel[3].startswith(("drawable", "mipmap", "font")):
            pass  # a drawable, font or icon is compiled only
        elif len(rel) > 4 and rel[2] == "res" and not rel[3].startswith("values") and self.named(base, {module}):
            pass  # a resource file that a test names (a backup rule, a shortcut) selects that test (#2607)
        else:
            self.whole.add(module)

    def result(self):
        tree, args, fuzz = self.tree, [], []
        for module in sorted(self.whole):
            if tree.has_tests(module):
                args += [tree.test_task(module), "--fail-fast"]
        for module in sorted(self.tests):
            names = sorted(n for n in self.tests[module] if not n.endswith("ScreenshotTest"))
            fuzz += [n for n in names if n.startswith("app.lensly.fuzz.")]
            names = [n for n in names if not n.startswith("app.lensly.fuzz.")]
            if names and module not in self.whole:
                args.append(tree.test_task(module))
                for name in names:
                    args += ["--tests", name]
                args.append("--fail-fast")
        tested = {a.rsplit(":", 1)[0] for a in args if a.startswith(":")}
        args = [tree.compile_task(m) for m in sorted(self.compile - tested)] + args
        if ":shared" in self.whole:
            fuzz = ["app.lensly.fuzz.*"]
        return args, fuzz


def lean_files(root, files):
    """The Lean files a change reaches: a changed one, one that names a changed file, or one that reads a directory holding it."""
    folder = os.path.join(root, "islands", "lean")
    picked = set()
    for leaf in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
        if not leaf.endswith(".lean"):
            continue
        text = read(os.path.join(folder, leaf))
        dirs = set()
        for literal in LITERAL.findall(text):
            target = os.path.normpath(os.path.join("islands", literal))
            if not target.startswith("..") and os.path.isdir(os.path.join(root, target)):
                dirs.add(target + "/")
        for path in files:
            if path == "islands/lean/" + leaf or os.path.basename(path) in text or any(path.startswith(d) for d in dirs):
                picked.add(leaf)
                break
    return sorted(picked)


def kani_modules(root, files):
    """The islands modules whose gate harnesses a change reaches: each changed islands/src/<module>.rs and the modules that use it
    (crate::<module>). Empty means every module: another file of the islands or of the Kani step changed."""
    src = os.path.join(root, "islands", "src")
    changed = set()
    for path in files:
        module = re.fullmatch(r"islands/src/(\w+)\.rs", path)
        if module and module.group(1) != "lib":
            changed.add(module.group(1))
        elif KANI_ALL.search(path) and not KANI_NONE.search(path):
            return []
    users = {}
    for leaf in os.listdir(src) if os.path.isdir(src) else []:
        if leaf.endswith(".rs"):
            for used in set(re.findall(r"\bcrate::(\w+)", read(os.path.join(src, leaf)))):
                users.setdefault(used, set()).add(leaf[:-3])
    todo = list(changed)
    while todo:
        for user in users.get(todo.pop(), ()):
            if user not in changed:
                changed.add(user)
                todo.append(user)
    return sorted(changed)


def kani_own(files):
    """The islands modules whose own source changed (islands/src/<module>.rs, not lib.rs): run-step.sh adds their nightly harnesses of
    at most 240 s to the gate (#2615, #2616)."""
    return sorted({m.group(1) for m in (re.fullmatch(r"islands/src/(\w+)\.rs", path) for path in files) if m and m.group(1) != "lib"})


def full(reason):
    log(reason + ", so everything runs")
    return {"wrapper": "true", "guards": " ".join(g for g, _ in GUARDS), "guards_run": "true", "selftest": "true", "lean": "",
            "lean_run": "true", "lean_all": "true", "deps": "true", "gradle": "full", "manifest": "true", "gradle_args": "",
            "fuzz": "true", "fuzz_tests": "", "kani": "", "kani_own": ""}


def decide(root, files):
    files = [f for f in (line.strip() for line in files) if f]
    if not files:
        return full("no changed files listed")
    gate = [f for f in files if GATE.search(f)]
    if gate:
        return full(gate[0] + " defines the gate")
    ci = any(CI_FILES.search(f) for f in files)
    guards = [g for g, inputs in GUARDS if ci or any(re.search(inputs, f) for f in files)]
    lean = lean_files(root, files)
    out = {"wrapper": str(any(WRAPPER.search(f) for f in files)).lower(), "guards": " ".join(guards), "guards_run": "true",
           "selftest": str(ci).lower(), "lean": " ".join(lean), "lean_run": str(bool(lean)).lower(), "lean_all": "false",
           "deps": str(any(DEPS.search(f) for f in files)).lower(), "gradle": "none", "manifest": "false", "gradle_args": "",
           "fuzz": "false", "fuzz_tests": "", "kani": " ".join(kani_modules(root, files)),
           "kani_own": " ".join(kani_own(files))}
    code = [f for f in files if not DOC.search(f)]
    hit = next((f for f in code if GRADLE_GLOBAL.search(f)), None)
    if hit:
        log(hit + " is an input of every Gradle task, so every Gradle step runs")
        out.update(gradle="full", manifest="true", fuzz="true")
    else:
        selection = Selection(Tree(root))
        for path in code:
            selection.add(path)
        args, fuzz = selection.result()
        bad = [a for a in args + fuzz if not re.fullmatch(r"[\w.:*-]+", a)]
        if bad:
            return full("the selection holds the unexpected word " + bad[0])
        if args or fuzz or selection.manifest:
            out.update(gradle="selected", manifest=str(selection.manifest).lower(), gradle_args=" ".join(args),
                       fuzz=str(bool(fuzz)).lower(), fuzz_tests=" ".join(fuzz))
    log("%d changed file(s), %d outside docs; guards: %s; self-test: %s; Lean: %s; Kani modules, if Kani runs: %s; Gradle: %s%s" % (
        len(files), len(code), out["guards"] or "none", out["selftest"], out["lean"] or "none", out["kani"] or "all", out["gradle"],
        " " + out["gradle_args"] if out["gradle_args"] else ""))
    return out


def main(argv):
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    if "--root" in argv:
        root = os.path.abspath(argv[argv.index("--root") + 1])
    try:
        if "--files" in argv:
            out = decide(root, sys.stdin.read().splitlines())
        elif "--base" in argv and argv[argv.index("--base") + 1:][:1] not in ([], [""]):
            base = argv[argv.index("--base") + 1]
            diff = subprocess.run(["git", "-C", root, "diff", "--name-only", "--no-renames", base + "...HEAD"],
                                  capture_output=True, text=True)
            out = decide(root, diff.stdout.splitlines()) if diff.returncode == 0 else full("the diff against %s failed" % base)
        else:
            out = full("no base commit (a push)")
    except Exception as error:  # the gate never fails here: any doubt runs everything
        out = full("scope.py failed (%r)" % error)
    for key, value in out.items():
        print("%s=%s" % (key, value))


if __name__ == "__main__":
    main(sys.argv[1:])
