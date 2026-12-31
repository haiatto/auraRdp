#requires -Version 7
param([switch]$Test)
& "$PSScriptRoot\..\..\Windows\Build.ps1" -Test:$Test
