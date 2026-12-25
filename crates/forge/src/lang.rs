//! The languages, where their tools come from and how each is built and started.
use serde::Serialize;

/// The small Linux base everything is installed into, straight from the Alpine project. Checked before it is unpacked.
pub const ALPINE: &str = "3.25";
pub struct Base { pub url: &'static str, pub sha256: &'static str, pub size: u64 }
/// Where packages come from unless the user names a copy that is nearer.
pub const SERVER: &str = "https://dl-cdn.alpinelinux.org/alpine";
#[cfg(target_arch = "x86_64")]
pub const BASE: Base = Base { url: "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/x86_64/alpine-minirootfs-3.25.1-x86_64.tar.gz", sha256: "b1382140c8e6c1b83d2aa7a1e2f1ea96d049110e9e75f79ea64af63ec0fa5a53", size: 3722961 };
#[cfg(target_arch = "aarch64")]
pub const BASE: Base = Base { url: "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.1-aarch64.tar.gz", sha256: "ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964", size: 4048131 };

#[derive(Serialize)]
pub struct Lang {
    pub id: &'static str, pub name: &'static str, pub file: &'static str, pub packages: &'static [&'static str],
    /// Turns the source into `./app`. Empty for languages that run as they are.
    pub build: &'static [&'static str], pub run: &'static [&'static str],
    /// A program whose presence means the language is installed.
    pub probe: &'static str,
    /// Megabytes to download and on the phone afterwards, roughly, with everything it needs.
    pub get: u32, pub keep: u32, pub hello: &'static str,
}
const NONE: &[&str] = &[]; const APP: &[&str] = &["./app"];
pub const LANGS: &[Lang] = &[
    Lang { id: "python", name: "Python", file: "main.py", packages: &["python3", "py3-pip"], build: NONE, run: &["python3", "-u", "main.py"], probe: "usr/bin/python3", get: 15, keep: 45, hello: "import platform\n\nprint(\"Hello from\", platform.machine())\nfor n in range(1, 6):\n    print(n, n * n)\n" },
    Lang { id: "c", name: "C", file: "main.c", packages: &["gcc", "musl-dev"], build: &["gcc", "-O2", "-Wall", "-o", "app", "main.c", "-lm"], run: APP, probe: "usr/bin/gcc", get: 70, keep: 210, hello: "#include <stdio.h>\n\nint main(void) {\n    puts(\"Hello from C\");\n    return 0;\n}\n" },
    Lang { id: "cpp", name: "C++", file: "main.cpp", packages: &["g++", "musl-dev"], build: &["g++", "-O2", "-Wall", "-std=c++23", "-o", "app", "main.cpp"], run: APP, probe: "usr/bin/g++", get: 90, keep: 260, hello: "#include <iostream>\n\nint main() {\n    std::cout << \"Hello from C++\\n\";\n}\n" },
    Lang { id: "rust", name: "Rust", file: "main.rs", packages: &["rust", "cargo", "gcc", "musl-dev"], build: &["rustc", "-O", "-o", "app", "main.rs"], run: APP, probe: "usr/bin/rustc", get: 230, keep: 640, hello: "fn main() {\n    let total: u64 = (1..=10).product();\n    println!(\"Hello from Rust, 10! = {total}\");\n}\n" },
    Lang { id: "js", name: "JavaScript", file: "main.js", packages: &["nodejs", "npm"], build: NONE, run: &["node", "main.js"], probe: "usr/bin/node", get: 35, keep: 100, hello: "console.log(`Hello from Node ${process.version}`);\n" },
    Lang { id: "ts", name: "TypeScript", file: "main.ts", packages: &["nodejs", "npm"], build: NONE, run: &["node", "main.ts"], probe: "usr/bin/node", get: 35, keep: 100, hello: "const words: string[] = [\"Hello\", \"from\", \"TypeScript\"];\nconsole.log(words.join(\" \"));\n" },
    Lang { id: "go", name: "Go", file: "main.go", packages: &["go"], build: &["go", "build", "-o", "app", "main.go"], run: APP, probe: "usr/bin/go", get: 60, keep: 200, hello: "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"Hello from Go\")\n}\n" },
    Lang { id: "zig", name: "Zig", file: "main.zig", packages: &["zig"], build: &["zig", "build-exe", "-O", "ReleaseSafe", "-femit-bin=app", "main.zig"], run: APP, probe: "usr/bin/zig", get: 80, keep: 350, hello: "const std = @import(\"std\");\n\npub fn main() void {\n    std.debug.print(\"Hello from Zig\\n\", .{});\n}\n" },
    Lang { id: "java", name: "Java", file: "Main.java", packages: &["openjdk21-jdk"], build: NONE, run: &["java", "-Xshare:auto", "Main.java"], probe: "usr/lib/jvm/java-21-openjdk/bin/javac", get: 90, keep: 260, hello: "public class Main {\n    public static void main(String[] args) {\n        System.out.println(\"Hello from Java\");\n    }\n}\n" },
    Lang { id: "ruby", name: "Ruby", file: "main.rb", packages: &["ruby"], build: NONE, run: &["ruby", "main.rb"], probe: "usr/bin/ruby", get: 10, keep: 40, hello: "3.times { |n| puts \"Hello from Ruby #{n}\" }\n" },
    Lang { id: "lua", name: "Lua", file: "main.lua", packages: &["lua5.4"], build: NONE, run: &["lua5.4", "main.lua"], probe: "usr/bin/lua5.4", get: 1, keep: 1, hello: "for i = 1, 3 do print(\"Hello from Lua\", i) end\n" },
    Lang { id: "perl", name: "Perl", file: "main.pl", packages: &["perl"], build: NONE, run: &["perl", "main.pl"], probe: "usr/bin/perl", get: 10, keep: 40, hello: "use strict;\nprint \"Hello from Perl\\n\";\n" },
    Lang { id: "php", name: "PHP", file: "main.php", packages: &["php85"], build: NONE, run: &["php85", "main.php"], probe: "usr/bin/php85", get: 5, keep: 20, hello: "<?php\necho \"Hello from PHP \", PHP_VERSION, \"\\n\";\n" },
    Lang { id: "bash", name: "Shell", file: "main.sh", packages: &["bash", "coreutils"], build: NONE, run: &["bash", "main.sh"], probe: "bin/bash", get: 3, keep: 8, hello: "echo \"Hello from $(uname -m)\"\n" },
    Lang { id: "asm", name: "Assembly", file: "main.S", packages: &["gcc", "musl-dev"], build: &["gcc", "-o", "app", "main.S"], run: APP, probe: "usr/bin/gcc", get: 70, keep: 210, hello: if cfg!(target_arch = "aarch64") { "    .global main\nmain:\n    stp x29, x30, [sp, -16]!\n    adrp x0, text\n    add x0, x0, :lo12:text\n    bl puts\n    mov w0, 0\n    ldp x29, x30, [sp], 16\n    ret\ntext: .asciz \"Hello from ARM\"\n    .section .note.GNU-stack,\"\",%progbits\n" } else { "    .globl main\nmain:\n    sub $8, %rsp\n    lea text(%rip), %rdi\n    call puts@plt\n    xor %eax, %eax\n    add $8, %rsp\n    ret\ntext: .asciz \"Hello from x86\"\n    .section .note.GNU-stack,\"\",@progbits\n" } },
];
/// Extra tools for bigger projects.
#[derive(Serialize)]
pub struct Extra { pub id: &'static str, pub name: &'static str, pub package: &'static str, pub keep: u32 }
const fn x(id: &'static str, name: &'static str, package: &'static str, keep: u32) -> Extra { Extra { id, name, package, keep } }
pub const EXTRA: &[Extra] = &[x("wine", "Windows programs", "wine tigervnc socat pulseaudio font-liberation", 1400), x("clang", "Clang", "clang23", 230), x("make", "Make", "make", 1), x("cmake", "CMake", "cmake", 65), x("git", "Git", "git", 20), x("gdb", "GDB debugger", "gdb", 20), x("curl", "curl", "curl", 6), x("ssh", "SSH", "openssh-client-default", 8), x("vim", "Vim", "vim", 40), x("nano", "Nano", "nano", 1), x("tmux", "tmux", "tmux", 2)];
pub fn find(id: &str) -> Option<&'static Lang> { LANGS.iter().find(|l| l.id == id) }
