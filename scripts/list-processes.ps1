# Dump the process table as one line per process: pid|ppid|name|commandline
#
# NOTE: why a separate FILE instead of building a -Command string from Gradle:
# that string has to survive TWO layers (Kotlin string -> powershell -Command) and there are
# three ways it silently dies, all of which look like "empty output" (i.e. "nothing to clean"):
#   1. "$($_.ProcessId)"  - PowerShell receives a literal \$ and errors with
#      "The term '\$_.ProcessId' is not recognized"
#   2. -Filter "Name='psmux.exe' or ..." - the inner quotes are stripped before delivery, so
#      "A positional parameter cannot be found that accepts argument 'or'"
#   3. a pipe inside the script with slightly wrong quoting - PowerShell reports char offsets
# With -File there is no nested quoting at all: PowerShell reads the file and runs it.
#
# NOTE: this file must stay ASCII-only. PowerShell 5.1 reads a BOM-less file as the ANSI
# code page (GBK on a Chinese Windows), so UTF-8 comments corrupt the script body.
Get-CimInstance Win32_Process | ForEach-Object {
    "$($_.ProcessId)|$($_.ParentProcessId)|$($_.Name)|$($_.CommandLine)"
}
