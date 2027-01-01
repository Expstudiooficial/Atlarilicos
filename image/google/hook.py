"""Connects Google.java: the last thing getPackageInfo does is to ask it."""
import re, sys
p = sys.argv[1]; t = open(p).read()
new, n = re.subn(r"(\.method public final getPackageInfo\(Ljava/lang/String;JI\)Landroid/content/pm/PackageInfo;\n(?:(?!\.end method).*\n)*?    move-result-object p0\n)(\n    return-object p0\n\.end method)",
    r"\1\n    invoke-static {p0}, Lcom/android/server/pm/Google;->answer(Landroid/content/pm/PackageInfo;)Landroid/content/pm/PackageInfo;\n\n    move-result-object p0\n\2", t)
if n != 1: sys.exit("Android's package manager looks different now. image/google/hook.py needs a look.")
open(p, "w").write(new)
