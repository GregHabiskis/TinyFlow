# SPDX-License-Identifier: GPL-3.0-or-later
# Generate a 16 kHz mono PCM16 test clip using the computer's local English SAPI voice.
$ErrorActionPreference = "Stop"
$folder = Join-Path $PSScriptRoot "..\app\build\test-audio"
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$voice = New-Object -ComObject SAPI.SpVoice
$stream = New-Object -ComObject SAPI.SpFileStream
$stream.Format.Type = 18
$stream.Open([IO.Path]::GetFullPath((Join-Path $folder "speech.pcm")), 3, $false)
try {
    $voice.AudioOutputStream = $stream
    $null = $voice.Speak("The quick brown fox jumps over the lazy dog. Today is a beautiful day.")
} finally {
    $stream.Close()
}
# SAPI writes the WAV container even when the filename has a .pcm extension.
$clip = Join-Path $folder "speech.pcm"
$bytes = [IO.File]::ReadAllBytes($clip)
if ([Text.Encoding]::ASCII.GetString($bytes, 0, 4) -eq "RIFF") {
    $i = 12
    while ($i + 8 -le $bytes.Length) {
        $length = [BitConverter]::ToInt32($bytes, $i + 4)
        if ([Text.Encoding]::ASCII.GetString($bytes, $i, 4) -eq "data") {
            $pcm = New-Object byte[] ($length + 28800)
            [Array]::Copy($bytes, ($i + 8), $pcm, 9600, $length)
            [IO.File]::WriteAllBytes($clip, $pcm)
            return
        }
        $i += 8 + $length + ($length % 2)
    }
    throw "Missing WAV audio data"
}
