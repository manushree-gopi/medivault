<#
.SYNOPSIS
    Seeds a local MediVault development backend with fictional demo data.

.DESCRIPTION
    Local-only helper that calls the public MediVault API to create two demo
    hospitals, approve them as super admin, add hospital staff, and register five
    fictional UNCLAIMED patient profiles. Refuses to target non-local hosts and
    requires DEMO_MODE=true and SUPER_ADMIN_MOBILES=9000000001 on the backend.
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = "http://localhost:8080"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

function Assert-LocalBaseUrl {
    param([Parameter(Mandatory)][string]$Url)

    $uri = $null
    if (-not [System.Uri]::TryCreate($Url, [System.UriKind]::Absolute, [ref]$uri)) {
        throw "Invalid -BaseUrl '$Url'. Provide an absolute http:// or https:// URL for localhost or 127.0.0.1."
    }
    if ($uri.Scheme -notin @("http", "https")) {
        throw "Refusing to run: unsupported scheme '$($uri.Scheme)'. Only http and https are allowed."
    }
    if ($uri.Host.ToLowerInvariant() -notin @("localhost", "127.0.0.1")) {
        throw "Refusing to run against host '$($uri.Host)'. This seed script only runs against localhost or 127.0.0.1."
    }
    if (-not [string]::IsNullOrEmpty($uri.UserInfo) -or -not [string]::IsNullOrEmpty($uri.Query) -or -not [string]::IsNullOrEmpty($uri.Fragment)) {
        throw "Refusing to run: -BaseUrl must be a plain base origin such as http://localhost:8080."
    }
    if ($uri.AbsolutePath -ne "/" -and -not [string]::IsNullOrEmpty($uri.AbsolutePath)) {
        throw "Refusing to run: -BaseUrl must not include a path ('$($uri.AbsolutePath)'). Example: http://localhost:8080"
    }

    return $Url.TrimEnd("/")
}

function Format-MaskedMobile {
    param([string]$Mobile)

    if ([string]::IsNullOrEmpty($Mobile) -or $Mobile.Length -lt 4) {
        return "XXXXXXXXXX"
    }
    return ("X" * ($Mobile.Length - 4)) + $Mobile.Substring($Mobile.Length - 4)
}

function Get-SafeErrorMessage {
    param(
        [Parameter(Mandatory)]$ErrorRecord,
        [object]$Response
    )

    $rawBody = $null
    $errorDetails = if ($null -ne $ErrorRecord.PSObject.Properties["ErrorDetails"]) { $ErrorRecord.ErrorDetails } else { $null }
    if ($null -ne $errorDetails -and $null -ne $errorDetails.PSObject.Properties["Message"] -and -not [string]::IsNullOrWhiteSpace($errorDetails.Message)) {
        $rawBody = $errorDetails.Message
    }
    elseif ($null -ne $Response -and $Response -is [System.Net.HttpWebResponse]) {
        $stream = $Response.GetResponseStream()
        if ($null -ne $stream) {
            $reader = New-Object System.IO.StreamReader($stream)
            try {
                $rawBody = $reader.ReadToEnd()
            }
            finally {
                $reader.Dispose()
            }
        }
    }

    if (-not [string]::IsNullOrWhiteSpace($rawBody)) {
        try {
            $parsed = $rawBody | ConvertFrom-Json
            if ($null -ne $parsed -and $null -ne $parsed.PSObject.Properties["error"] -and -not [string]::IsNullOrWhiteSpace([string]$parsed.error)) {
                return [string]$parsed.error
            }
        }
        catch {
            # Ignore non-JSON error bodies and fall back to exception message.
        }
    }

    return $ErrorRecord.Exception.Message
}

function Safe {
    param(
        [Parameter(Mandatory)][string]$Description,
        [Parameter(Mandatory)][string]$Method,
        [Parameter(Mandatory)][string]$Path,
        [hashtable]$Headers = @{},
        [object]$Body = $null
    )

    $requestParams = @{
        Uri             = "$script:ApiBaseUrl$Path"
        Method          = $Method
        UseBasicParsing = $true
    }
    if ($Headers.Count -gt 0) {
        $requestParams.Headers = $Headers
    }
    if ($null -ne $Body) {
        $json = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Depth 10 -Compress }
        $requestParams.ContentType = "application/json; charset=utf-8"
        $requestParams.Body = [System.Text.Encoding]::UTF8.GetBytes($json)
    }

    try {
        $response = Invoke-WebRequest @requestParams
        $statusCode = [int]$response.StatusCode
        $data = if ([string]::IsNullOrWhiteSpace($response.Content)) {
            $null
        }
        else {
            $response.Content | ConvertFrom-Json
        }
        Write-Host ("[{0}] {1}" -f $statusCode, $Description)
        return [pscustomobject]@{
            Ok         = $true
            StatusCode = $statusCode
            Skipped    = $false
            Data       = $data
            Error      = $null
        }
    }
    catch {
        $resp = if ($null -ne $_.Exception.PSObject.Properties["Response"]) { $_.Exception.Response } else { $null }
        $statusCode = 0
        if ($null -ne $resp -and $null -ne $resp.PSObject.Properties["StatusCode"] -and $null -ne $resp.StatusCode) {
            $statusCode = [int]$resp.StatusCode
        }
        $errorMsg = Get-SafeErrorMessage -ErrorRecord $_ -Response $resp

        if ($statusCode -eq 409) {
            Write-Host ("[409] {0} - already exists, skipping" -f $Description) -ForegroundColor Yellow
            return [pscustomobject]@{
                Ok         = $true
                StatusCode = 409
                Skipped    = $true
                Data       = $null
                Error      = $errorMsg
            }
        }

        if ($statusCode -gt 0) {
            Write-Host ("[{0}] {1} - {2}" -f $statusCode, $Description, $errorMsg) -ForegroundColor Red
        }
        else {
            Write-Host ("[ERR] {0} - {1}" -f $Description, $errorMsg) -ForegroundColor Red
        }

        return [pscustomobject]@{
            Ok         = $false
            StatusCode = $statusCode
            Skipped    = $false
            Data       = $null
            Error      = $errorMsg
        }
    }
}

function Login {
    param([Parameter(Mandatory)][string]$Mobile)

    $masked = Format-MaskedMobile -Mobile $Mobile
    $otpRes = Safe -Description "Request OTP ($masked)" -Method "POST" -Path "/api/auth/otp/request" -Body @{
        mobile = $Mobile
    }
    if (-not $otpRes.Ok) {
        if ($otpRes.StatusCode -eq 429) {
            throw "OTP rate limit exceeded for $masked (3 requests per 10 minutes). Wait and try again."
        }
        throw "Could not request OTP for $masked (HTTP $($otpRes.StatusCode)). Ensure the backend is running at $script:ApiBaseUrl."
    }

    $demoOtp = $null
    if ($null -ne $otpRes.Data -and $null -ne $otpRes.Data.PSObject.Properties["demoOtp"]) {
        $demoOtp = [string]$otpRes.Data.demoOtp
    }
    if ([string]::IsNullOrWhiteSpace($demoOtp)) {
        throw "demoOtp was missing from /api/auth/otp/request response. Start the backend with DEMO_MODE=true before running this script."
    }

    $verifyRes = Safe -Description "Verify OTP ($masked)" -Method "POST" -Path "/api/auth/otp/verify" -Body @{
        mobile = $Mobile
        otp    = $demoOtp
    }
    $demoOtp = $null

    $accessToken = $null
    if ($null -ne $verifyRes.Data -and $null -ne $verifyRes.Data.PSObject.Properties["accessToken"]) {
        $accessToken = [string]$verifyRes.Data.accessToken
    }
    if (-not $verifyRes.Ok -or [string]::IsNullOrWhiteSpace($accessToken)) {
        throw "Failed to verify OTP for $masked (HTTP $($verifyRes.StatusCode))."
    }

    # Return Authorization header ready for Invoke-WebRequest without printing tokens or OTPs.
    return @{
        Authorization = "Bearer $accessToken"
    }
}

function Ensure-Hospital {
    param(
        [Parameter(Mandatory)][hashtable]$AdminHeaders,
        [Parameter(Mandatory)][hashtable]$Hospital
    )

    $mineRes = Safe -Description "Check existing hospitals for '$($Hospital.Name)'" -Method "GET" -Path "/api/hospitals/mine" -Headers $AdminHeaders
    if (-not $mineRes.Ok) {
        throw "Failed to query caller hospitals for '$($Hospital.Name)' (HTTP $($mineRes.StatusCode))."
    }

    $mineList = if ($null -eq $mineRes.Data) { @() } else { @($mineRes.Data) }
    $matches = @(
        $mineList | Where-Object {
            $null -ne $_ -and $_.registrationNumber -eq $Hospital.RegistrationNumber
        }
    )
    if ($matches.Count -gt 0) {
        $existing = @($matches | Where-Object { $_.status -eq "ACTIVE" }) | Select-Object -First 1
        if ($null -eq $existing) {
            $existing = $matches[0]
        }
        Write-Host ("      Hospital '{0}' ({1}) already exists (status: {2}), skipping registration" -f $Hospital.Name, $Hospital.RegistrationNumber, $existing.status) -ForegroundColor Yellow
        return $existing
    }

    $regRes = Safe -Description "Register hospital '$($Hospital.Name)'" -Method "POST" -Path "/api/hospitals" -Headers $AdminHeaders -Body @{
        name               = $Hospital.Name
        registrationNumber = $Hospital.RegistrationNumber
        city               = $Hospital.City
        adminName          = $Hospital.AdminName
    }
    if (-not $regRes.Ok -or $null -eq $regRes.Data) {
        throw "Failed to register hospital '$($Hospital.Name)' (HTTP $($regRes.StatusCode))."
    }
    return $regRes.Data
}

function Get-HospitalPatientMap {
    param(
        [Parameter(Mandatory)][string]$HospitalId,
        [Parameter(Mandatory)][string]$HospitalName,
        [Parameter(Mandatory)][hashtable]$Headers
    )

    $byName = @{}
    $page = 0
    $totalPages = 1

    while ($page -lt $totalPages) {
        $listRes = Safe -Description "List patients for '$HospitalName' (page $page)" -Method "GET" -Path ("/api/hospitals/{0}/patients?page={1}&size=50" -f $HospitalId, $page) -Headers $Headers
        if (-not $listRes.Ok -or $null -eq $listRes.Data) {
            throw "Failed to list patients for '$HospitalName' (HTTP $($listRes.StatusCode))."
        }

        if ($null -ne $listRes.Data.PSObject.Properties["totalPages"]) {
            $totalPages = [int]$listRes.Data.totalPages
        }
        $items = if ($null -eq $listRes.Data.content) { @() } else { @($listRes.Data.content) }
        foreach ($item in $items) {
            if ($null -ne $item -and -not [string]::IsNullOrWhiteSpace([string]$item.fullName)) {
                $key = ([string]$item.fullName).Trim().ToLowerInvariant()
                $byName[$key] = $item
            }
        }
        $page++
    }

    return $byName
}

$script:ApiBaseUrl = Assert-LocalBaseUrl -Url $BaseUrl
Write-Host ("Seeding fictional demo data against {0}..." -f $script:ApiBaseUrl)

# Fictional demo configuration.
$superAdminMobile = "9000000001"

$hospitals = @(
    @{
        Key                = "kaveri"
        Name               = "Kaveri Care Hospital"
        RegistrationNumber = "DEMO-KCH-001"
        City               = "Salem"
        AdminMobile        = "9000000102"
        AdminName          = "Meenakshi Raghavan"
        Staff              = @(
            @{ Mobile = "9000000104"; FullName = "Divya Lakshmi"; Role = "FRONT_DESK" }
            @{ Mobile = "9000000105"; FullName = "Dr. Arvind Sekar"; Role = "DOCTOR" }
        )
    }
    @{
        Key                = "annai"
        Name               = "Annai Velan Multispeciality Hospital"
        RegistrationNumber = "DEMO-AVM-002"
        City               = "Coimbatore"
        AdminMobile        = "9000000103"
        AdminName          = "Karthik Subramanian"
        Staff              = @(
            @{ Mobile = "9000000106"; FullName = "Dr. Nandhini Balaji"; Role = "DOCTOR" }
        )
    }
)

$patients = @(
    @{ HospitalKey = "kaveri"; FullName = "Priya Venkatesan"; Dob = "1994-03-12"; Gender = "FEMALE"; ContactMobile = "9000000201"; Aadhaar = "012345678101" }
    @{ HospitalKey = "kaveri"; FullName = "Suresh Kumar"; Dob = "1988-11-05"; Gender = "MALE"; ContactMobile = "9000000202"; Aadhaar = "012345678102" }
    @{ HospitalKey = "kaveri"; FullName = "Lakshmi Narayanan"; Dob = "1962-07-21"; Gender = "FEMALE"; ContactMobile = "9000000203"; Aadhaar = "012345678103" }
    @{ HospitalKey = "kaveri"; FullName = "Rahul Prakash"; Dob = "2015-01-30"; Gender = "MALE"; ContactMobile = "9000000202"; Aadhaar = "012345678104" }
    @{ HospitalKey = "annai"; FullName = "Fatima Begum"; Dob = "1975-09-09"; Gender = "FEMALE"; ContactMobile = "9000000205"; Aadhaar = "012345678105" }
)

# 1. Admins log in and register their hospitals.
$hospitalState = @{}
foreach ($hospital in $hospitals) {
    $adminHeaders = Login -Mobile $hospital.AdminMobile
    $record = Ensure-Hospital -AdminHeaders $adminHeaders -Hospital $hospital
    $hospitalState[$hospital.Key] = @{
        Id           = [string]$record.id
        Name         = $hospital.Name
        Status       = [string]$record.status
        AdminHeaders = $adminHeaders
        Staff        = $hospital.Staff
    }
}

# 2. Super admin approves both hospitals.
$superAdminHeaders = Login -Mobile $superAdminMobile
foreach ($hospital in $hospitals) {
    $state = $hospitalState[$hospital.Key]
    if ($state.Status -eq "REJECTED") {
        throw "Hospital '$($state.Name)' is REJECTED and cannot be seeded."
    }

    $approveRes = Safe -Description "Approve hospital '$($state.Name)'" -Method "POST" -Path ("/api/admin/hospitals/{0}/approve" -f $state.Id) -Headers $superAdminHeaders
    if ($approveRes.StatusCode -eq 404) {
        throw "Approving hospital '$($state.Name)' failed with HTTP 404. Ensure SUPER_ADMIN_MOBILES=$superAdminMobile is set on the backend, restart it, and re-run."
    }
    if (-not $approveRes.Ok) {
        throw "Failed to approve hospital '$($state.Name)' (HTTP $($approveRes.StatusCode))."
    }
}

# 3. Each hospital admin adds their staff.
foreach ($hospital in $hospitals) {
    $state = $hospitalState[$hospital.Key]
    foreach ($member in $state.Staff) {
        $staffRes = Safe -Description "Add staff '$($member.FullName)' ($($member.Role)) to '$($state.Name)'" -Method "POST" -Path ("/api/hospitals/{0}/staff" -f $state.Id) -Headers $state.AdminHeaders -Body @{
            mobile   = $member.Mobile
            fullName = $member.FullName
            role     = $member.Role
        }
        if (-not $staffRes.Ok) {
            throw "Failed to add staff '$($member.FullName)' to '$($state.Name)' (HTTP $($staffRes.StatusCode))."
        }
    }
}

# 4. Create patients (Divya Lakshmi FRONT_DESK for Kaveri; Karthik Subramanian HOSPITAL_ADMIN for Annai Velan).
$kaveriFrontDeskHeaders = Login -Mobile "9000000104"
$patientCreators = @{
    kaveri = $kaveriFrontDeskHeaders
    annai  = $hospitalState["annai"].AdminHeaders
}

$createdPatientsByKey = @{}
foreach ($patient in $patients) {
    $state = $hospitalState[$patient.HospitalKey]
    $creatorHeaders = $patientCreators[$patient.HospitalKey]
    $createRes = Safe -Description "Create patient '$($patient.FullName)' at '$($state.Name)'" -Method "POST" -Path ("/api/hospitals/{0}/patients" -f $state.Id) -Headers $creatorHeaders -Body @{
        fullName      = $patient.FullName
        dob           = $patient.Dob
        gender        = $patient.Gender
        contactMobile = $patient.ContactMobile
        aadhaar       = $patient.Aadhaar
    }
    if (-not $createRes.Ok) {
        throw "Failed to create patient '$($patient.FullName)' at '$($state.Name)' (HTTP $($createRes.StatusCode))."
    }
    if ($null -ne $createRes.Data) {
        $lookupKey = "{0}|{1}" -f $patient.HospitalKey, $patient.FullName.Trim().ToLowerInvariant()
        $createdPatientsByKey[$lookupKey] = $createRes.Data
    }
}

# 5. Fetch active patient lists per hospital so MV-ID and status stay accurate even when 409 skips creation.
$hospitalPatientMaps = @{}
foreach ($hospital in $hospitals) {
    $state = $hospitalState[$hospital.Key]
    $hospitalPatientMaps[$hospital.Key] = Get-HospitalPatientMap -HospitalId $state.Id -HospitalName $state.Name -Headers $patientCreators[$hospital.Key]
}

$summaryRows = foreach ($patient in $patients) {
    $state = $hospitalState[$patient.HospitalKey]
    $nameKey = $patient.FullName.Trim().ToLowerInvariant()
    $listed = $hospitalPatientMaps[$patient.HospitalKey][$nameKey]
    $created = $createdPatientsByKey[("{0}|{1}" -f $patient.HospitalKey, $nameKey)]

    $mvId = if ($null -ne $listed) {
        [string]$listed.mvId
    }
    elseif ($null -ne $created) {
        [string]$created.mvId
    }
    else {
        "(not linked to hospital)"
    }

    $status = if ($null -ne $listed) {
        [string]$listed.status
    }
    elseif ($null -ne $created) {
        [string]$created.status
    }
    else {
        "UNKNOWN"
    }

    [pscustomobject]@{
        "Patient Name" = $patient.FullName
        "MV-ID"        = $mvId
        "Status"       = $status
        "Login Mobile" = $patient.ContactMobile
        "Hospital"     = $state.Name
    }
}

Write-Host ""
Write-Host "Demo Patients Summary (use Login Mobile + MV-ID to test claiming):"
Write-Host (($summaryRows | Format-Table -AutoSize | Out-String).TrimEnd())
