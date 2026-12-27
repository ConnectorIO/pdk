/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

// Layers shared by wired and wireless M-Bus.
//
// References:
// - EN 13757-3 application protocols (data records)
// - EN 13757-4 wireless M-Bus communication (extended link layer)
// - EN 13757-7 transport and security services (transport header, AFL)
// - Open Metering System Specification, Volume 2

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Control information (CI) field
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[enum uint 8 MBusHeaderType
    ['0'  NONE                ] // no transport header, data follows the CI
    ['1'  SHORT               ] // access number, status, configuration
    ['2'  LONG                ] // meter address followed by the short header
    ['3'  COMPACT             ] // no header, format signature and data CRC, values without DIB/VIB
    ['4'  COMPACT_SHORT       ] // short header followed by a compact frame
    ['5'  FORMAT              ] // description of the DIB/VIB used by compact frames
    ['6'  FORMAT_SHORT        ] // short header followed by a format frame
    ['7'  FIXED               ] // legacy fixed data structure
    ['8'  ELL_SHORT           ] // extended link layer I
    ['9'  ELL_SESSION         ] // extended link layer II
    ['10' ELL_ADDRESS         ] // extended link layer III
    ['11' ELL_ADDRESS_SESSION ] // extended link layer IV
    ['12' AFL                 ] // authentication and fragmentation layer
]

[enum uint 8 MBusControlInformation(MBusHeaderType headerType)
    ['0x50' APPLICATION_RESET_OR_SELECT         ['NONE'               ]]
    ['0x51' COMMAND                             ['NONE'               ]]
    ['0x52' SELECTION_OF_DEVICE                 ['NONE'               ]]
    ['0x53' APPLICATION_RESET_OR_SELECT_LONG    ['LONG'               ]]
    ['0x54' REQUEST_SELECTED_APPLICATION        ['NONE'               ]]
    ['0x55' REQUEST_SELECTED_APPLICATION_LONG   ['LONG'               ]]
    ['0x5A' COMMAND_SHORT                       ['SHORT'              ]]
    ['0x5B' COMMAND_LONG                        ['LONG'               ]]
    ['0x5C' SYNCHRONIZE_ACTION                  ['NONE'               ]]
    ['0x5F' SECURITY_INFORMATION_COMMAND_LONG   ['LONG'               ]]
    ['0x60' DLMS_COMMAND_LONG                   ['LONG'               ]]
    ['0x61' DLMS_COMMAND_SHORT                  ['SHORT'              ]]
    ['0x64' OBIS_COMMAND_LONG                   ['LONG'               ]]
    ['0x65' OBIS_COMMAND_SHORT                  ['SHORT'              ]]
    ['0x66' SELECTED_APPLICATION                ['NONE'               ]]
    ['0x67' SELECTED_APPLICATION_SHORT          ['SHORT'              ]]
    ['0x68' SELECTED_APPLICATION_LONG           ['LONG'               ]]
    ['0x69' FORMAT_FRAME                        ['FORMAT'             ]]
    ['0x6A' FORMAT_FRAME_SHORT                  ['FORMAT_SHORT'       ]]
    ['0x6C' CLOCK_SYNCHRONIZATION_ABSOLUTE      ['LONG'               ]]
    ['0x6D' CLOCK_SYNCHRONIZATION_RELATIVE      ['LONG'               ]]
    ['0x6E' APPLICATION_ERROR_SHORT             ['SHORT'              ]]
    ['0x6F' APPLICATION_ERROR_LONG              ['LONG'               ]]
    ['0x70' APPLICATION_ERROR                   ['NONE'               ]]
    ['0x71' ALARM                               ['NONE'               ]]
    ['0x72' RESPONSE_LONG                       ['LONG'               ]]
    ['0x73' RESPONSE_FIXED                      ['FIXED'              ]]
    ['0x74' ALARM_SHORT                         ['SHORT'              ]]
    ['0x75' ALARM_LONG                          ['LONG'               ]]
    ['0x78' RESPONSE                            ['NONE'               ]]
    ['0x79' RESPONSE_COMPACT                    ['COMPACT'            ]]
    ['0x7A' RESPONSE_SHORT                      ['SHORT'              ]]
    ['0x7B' RESPONSE_COMPACT_SHORT              ['COMPACT_SHORT'      ]]
    ['0x7C' DLMS_RESPONSE_LONG                  ['LONG'               ]]
    ['0x7D' DLMS_RESPONSE_SHORT                 ['SHORT'              ]]
    ['0x7E' OBIS_RESPONSE_SHORT                 ['SHORT'              ]]
    ['0x7F' OBIS_RESPONSE_LONG                  ['LONG'               ]]
    ['0x80' TRANSPORT_LAYER_TO_DEVICE_LONG      ['LONG'               ]]
    ['0x8A' TRANSPORT_LAYER_FROM_DEVICE_SHORT   ['SHORT'              ]]
    ['0x8B' TRANSPORT_LAYER_FROM_DEVICE_LONG    ['LONG'               ]]
    ['0x8C' EXTENDED_LINK_LAYER_I               ['ELL_SHORT'          ]]
    ['0x8D' EXTENDED_LINK_LAYER_II              ['ELL_SESSION'        ]]
    ['0x8E' EXTENDED_LINK_LAYER_III             ['ELL_ADDRESS'        ]]
    ['0x8F' EXTENDED_LINK_LAYER_IV              ['ELL_ADDRESS_SESSION']]
    ['0x90' AUTHENTICATION_FRAGMENTATION_LAYER  ['AFL'                ]]
    ['0xB8' BAUD_RATE_300                       ['NONE'               ]]
    ['0xB9' BAUD_RATE_600                       ['NONE'               ]]
    ['0xBA' BAUD_RATE_1200                      ['NONE'               ]]
    ['0xBB' BAUD_RATE_2400                      ['NONE'               ]]
    ['0xBC' BAUD_RATE_4800                      ['NONE'               ]]
    ['0xBD' BAUD_RATE_9600                      ['NONE'               ]]
    ['0xBE' BAUD_RATE_19200                     ['NONE'               ]]
    ['0xBF' BAUD_RATE_38400                     ['NONE'               ]]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Everything between the link layer and the data records.
// numBytes is the number of bytes including the CI field itself. Encrypted parts are kept as raw bytes, they are parsed
// with the same types after decryption.
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[discriminatedType MBusUserData(uint 16 numBytes)                                              byteOrder='LITTLE_ENDIAN'
    [simple  uint 8         controlInformation                                                  ]
    [virtual MBusControlInformation knownInformation 'CAST(controlInformation, "MBusControlInformation")']
    // Unknown and manufacturer specific (0xA0 - 0xB7) values are treated as "no header".
    [virtual MBusHeaderType headerType 'knownInformation == null ? MBusHeaderType.NONE : knownInformation.headerType']
    [typeSwitch headerType
        ['SHORT'               *ShortHeader(uint 8 controlInformation)
            [simple MBusShortHeader          header                                             ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['LONG'                *LongHeader(uint 8 controlInformation)
            [simple MBusLongHeader           header                                             ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['COMPACT'             *Compact
            [simple uint 16                  formatSignature                                    ]
            [simple uint 16                  fullFrameCrc                                       ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['COMPACT_SHORT'       *CompactShortHeader
            // The compact frame itself is subject to encryption, so it can be parsed only later on.
            [simple MBusShortHeader          header                                             ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['FORMAT'              *Format
            [simple MBusFormatFrame('numBytes - curPos') format                               ]
        ]
        ['FORMAT_SHORT'        *FormatShortHeader
            [simple MBusShortHeader          header                                             ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['FIXED'               *Fixed
            [simple MBusFixedData            fixedData                                          ]
        ]
        ['ELL_SHORT'           *ExtendedLinkLayerShort
            [simple MBusCommunicationControl communicationControl                               ]
            [simple uint 8                   accessNumber                                       ]
            [simple MBusUserData('numBytes - curPos') payload                                 ]
        ]
        ['ELL_SESSION'         *ExtendedLinkLayerSession
            [simple MBusCommunicationControl communicationControl                               ]
            [simple uint 8                   accessNumber                                       ]
            [simple MBusSessionNumber        sessionNumber                                      ]
            // MBusSessionPayload, encrypted if sessionNumber.encryption is not NONE
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['ELL_ADDRESS'         *ExtendedLinkLayerAddress
            [simple MBusCommunicationControl communicationControl                               ]
            [simple uint 8                   accessNumber                                       ]
            [simple MBusLinkAddress          address                                            ]
            [simple MBusUserData('numBytes - curPos') payload                                 ]
        ]
        ['ELL_ADDRESS_SESSION' *ExtendedLinkLayerAddressSession
            [simple MBusCommunicationControl communicationControl                               ]
            [simple uint 8                   accessNumber                                       ]
            [simple MBusLinkAddress          address                                            ]
            [simple MBusSessionNumber        sessionNumber                                      ]
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        ['AFL'                 *AuthenticationFragmentation
            [simple MBusAuthenticationFragmentationHeader header                                ]
            // MBusUserData, or a part of it when the message is fragmented
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
        [*                     *NoHeader(uint 8 controlInformation)
            [array  byte                     data   count 'numBytes - curPos'                 ]
        ]
    ]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Addresses
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

// Order of the fields as used by the wireless link layer, by the ELL and by initialization vectors.
[type MBusLinkAddress                                                                        byteOrder='LITTLE_ENDIAN'
    [simple uint 16 manufacturer        ] // three letters, 5 bits each
    [simple uint 32 identificationNumber] // 8 digits, BCD
    [simple uint 8  version             ]
    [simple uint 8  deviceType          ] // see MBusDeviceType
]

// Order of the fields as used by the transport layer and for secondary addressing.
[type MBusMeterAddress                                                                       byteOrder='LITTLE_ENDIAN'
    [simple uint 32 identificationNumber]
    [simple uint 16 manufacturer        ]
    [simple uint 8  version             ]
    [simple uint 8  deviceType          ]
]

[enum uint 8 MBusDeviceType
    ['0x00' OTHER                         ]
    ['0x01' OIL                           ]
    ['0x02' ELECTRICITY                   ]
    ['0x03' GAS                           ]
    ['0x04' HEAT                          ]
    ['0x05' STEAM                         ]
    ['0x06' WARM_WATER                    ]
    ['0x07' WATER                         ]
    ['0x08' HEAT_COST_ALLOCATOR           ]
    ['0x09' COMPRESSED_AIR                ]
    ['0x0A' COOLING_OUTLET                ]
    ['0x0B' COOLING_INLET                 ]
    ['0x0C' HEAT_INLET                    ]
    ['0x0D' HEAT_COOLING                  ]
    ['0x0E' BUS_SYSTEM_COMPONENT          ]
    ['0x0F' UNKNOWN                       ]
    ['0x14' CALORIFIC_VALUE               ]
    ['0x15' HOT_WATER                     ]
    ['0x16' COLD_WATER                    ]
    ['0x17' DUAL_REGISTER_WATER           ]
    ['0x18' PRESSURE                      ]
    ['0x19' AD_CONVERTER                  ]
    ['0x1A' SMOKE_DETECTOR                ]
    ['0x1B' ROOM_SENSOR                   ]
    ['0x1C' GAS_DETECTOR                  ]
    ['0x20' BREAKER                       ]
    ['0x21' VALVE                         ]
    ['0x25' CUSTOMER_UNIT                 ]
    ['0x28' WASTE_WATER                   ]
    ['0x29' GARBAGE                       ]
    ['0x2A' CARBON_DIOXIDE                ]
    ['0x31' COMMUNICATION_CONTROLLER      ]
    ['0x32' UNIDIRECTIONAL_REPEATER       ]
    ['0x33' BIDIRECTIONAL_REPEATER        ]
    ['0x36' RADIO_CONVERTER_SYSTEM_SIDE   ]
    ['0x37' RADIO_CONVERTER_METER_SIDE    ]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Transport layer headers and security
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[type MBusShortHeader                                                                        byteOrder='LITTLE_ENDIAN'
    [simple uint 8                 accessNumber ]
    [simple uint 8                 status       ]
    [simple MBusConfigurationField configuration]
]

[type MBusLongHeader                                                                         byteOrder='LITTLE_ENDIAN'
    [simple MBusMeterAddress       address      ]
    [simple uint 8                 accessNumber ]
    [simple uint 8                 status       ]
    [simple MBusConfigurationField configuration]
]

[enum uint 5 MBusSecurityMode
    ['0'  NONE                  ]
    ['1'  MANUFACTURER_SPECIFIC ]
    ['2'  DES_CBC_ZERO_IV       ]
    ['3'  DES_CBC_DYNAMIC_IV    ]
    ['4'  AES_CBC_STATIC_IV     ]
    ['5'  AES_CBC_DYNAMIC_IV    ]
    ['6'  RESERVED_6            ]
    ['7'  AES_CBC_EPHEMERAL_KEY ]
    ['8'  AES_CTR_CMAC          ]
    ['9'  AES_GCM               ]
    ['10' AES_CCM               ]
    ['13' TLS                   ]
]

[type MBusConfigurationField                                                                 byteOrder='LITTLE_ENDIAN'
    // Modes 5 and 7: NNNNCCHH / NNNN0000, N is the number of encrypted 16 byte blocks
    // Modes 10 and 13: number of encrypted bytes
    [simple   uint 8  encryptedLength                                                          ]
    // Mode 5: bidirectional, accessibility, synchronous. Mode 7 and above: content of message (2 bits)
    [simple   uint 3  flags                                                                    ]
    [simple   uint 5  securityMode                                                             ]
    // Configuration field extension: 0VDDKKKK, V key version present, D key derivation function, K key id
    [optional uint 8  extension        'securityMode == 7 || securityMode == 10 || securityMode == 13']
    // 00IIIIOO, O size of the authentication tag
    [optional uint 8  extension2       'securityMode == 10'                                    ]
    [optional uint 8  keyVersion       'securityMode == 10 && (extension & 0x40) != 0'         ]
    [optional uint 32 messageCounter   'securityMode == 10'                                    ]
]

// Communication control field of the extended link layer
[type MBusCommunicationControl
    [simple bit bidirectional ]
    [simple bit responseDelay ]
    [simple bit synchronous   ]
    [simple bit hopCount      ] // set by repeaters, zero in the initialization vector
    [simple bit priority      ]
    [simple bit accessibility ]
    [simple bit repeatedAccess]
    [simple bit reserved1     ]
]

// Transmitted as little endian uint 32: EEETTTTT TTTTTTTT TTTTTTTT TTTTSSSS
// (encryption, time in minutes, session). It becomes a part of the initialization vector.
[type MBusSessionNumber                                                                      byteOrder='LITTLE_ENDIAN'
    [simple  uint 32 value                                   ]
    [virtual uint 32 encryption 'value >> 29'                ] // 0 none, 1 AES-128-CTR
    [virtual uint 32 sessionTime'(value >> 4) & 0x01FFFFFF'  ]
    [virtual uint 32 sessionId  'value & 0x0F'               ]
]

// Content protected by the extended link layer (after decryption)
[type MBusSessionPayload(uint 16 numBytes)                                                     byteOrder='LITTLE_ENDIAN'
    // A mismatch usually means that a wrong key has been used
    [implicit   uint 16 crc 'STATIC_CALL("crc", payload)'                                     ]
    [simple     MBusUserData('numBytes - curPos') payload                                     ]
    [validation 'crc == STATIC_CALL("crc", payload)' "CRC of the payload"                     ]
]

[type MBusAuthenticationFragmentationHeader                                                  byteOrder='LITTLE_ENDIAN'
    // Number of bytes following this field up to and including the last AFL field
    [implicit uint 8  headerLength                 'lengthInBytes - 1'                              ]
    [simple   uint 8  fragmentId                                                              ]
    [simple   bit     reserved1                                                               ]
    [simple   bit     moreFragments                                                           ]
    [simple   bit     messageControlPresent                                                   ]
    [simple   bit     messageLengthPresent                                                    ]
    [simple   bit     messageCounterPresent                                                   ]
    [simple   bit     macPresent                                                              ]
    [simple   bit     keyInformationPresent                                                   ]
    [simple   bit     reserved2                                                               ]
    [optional uint 8  messageControl         'messageControlPresent'                          ]
    [optional uint 16 keyInformation         'keyInformationPresent'                          ]
    [optional uint 32 messageCounter         'messageCounterPresent'                          ]
    [virtual  uint 8  messageLengthSize      'messageLengthPresent ? 2 : 0'                   ]
    [array    byte    mac                    count 'macPresent ? headerLength + 1 - curPos - messageLengthSize : 0']
    [optional uint 16 messageLength          'messageLengthPresent'                           ]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Variable data records (EN 13757-3). Shared by wired and wireless M-Bus.
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[type MBusVariableData(uint 16 numBytes)
    [array MBusDataRecord('numBytes - curPos') records length 'numBytes'                      ]
]

[enum uint 2 MBusFunction
    ['0' INSTANTANEOUS]
    ['1' MAXIMUM      ]
    ['2' MINIMUM      ]
    ['3' ERROR        ]
]

[enum uint 4 MBusDataCoding(uint 8 numBytes)
    ['0x0' NO_DATA           ['0']]
    ['0x1' INT8              ['1']]
    ['0x2' INT16             ['2']]
    ['0x3' INT24             ['3']]
    ['0x4' INT32             ['4']]
    ['0x5' REAL32            ['4']]
    ['0x6' INT48             ['6']]
    ['0x7' INT64             ['8']]
    ['0x8' READOUT_SELECTION ['0']]
    ['0x9' BCD_2_DIGIT       ['1']]
    ['0xA' BCD_4_DIGIT       ['2']]
    ['0xB' BCD_6_DIGIT       ['3']]
    ['0xC' BCD_8_DIGIT       ['4']]
    ['0xD' VARIABLE_LENGTH   ['0']]
    ['0xE' BCD_12_DIGIT      ['6']]
    ['0xF' SPECIAL_FUNCTION  ['0']]
]

// numBytes is the number of bytes up to the end of all records
[discriminatedType MBusDataRecord(uint 16 numBytes)                                          byteOrder='LITTLE_ENDIAN'
    // Data information field (DIF)
    [simple        bit            extension                                                   ]
    [simple        uint 1         storageNumberLsb                                            ]
    [simple        MBusFunction   functionField                                               ]
    [simple        MBusDataCoding coding                                                      ]
    [typeSwitch coding
        // 0x0F manufacturer specific data up to the end, 0x1F same but more records follow in next telegram. Other
        // special functions have no data: 0x2F idle filler, 0x7F global readout request
        ['SPECIAL_FUNCTION' *Special
            [virtual  bit                           dataFunction 'functionField == MBusFunction.INSTANTANEOUS || functionField == MBusFunction.MAXIMUM']
            [virtual  bit                           manufacturerSpecific '!extension && storageNumberLsb == 0 && dataFunction']
            [array    byte                          data      count 'manufacturerSpecific ? numBytes - curPos : 0']
        ]
        ['VARIABLE_LENGTH'  *Variable(bit extension)
            [optional MBusDataInformationExtension  dife      'extension'                     ]
            [simple   MBusValueInformation          vib                                       ]
            [simple   MBusVariableLength            lvar                                      ]
            [array    byte                          data      count 'lvar.numBytes'           ]
        ]
        [*                  *Fixed(bit extension, MBusDataCoding coding)
            [optional MBusDataInformationExtension  dife      'extension'                     ]
            [simple   MBusValueInformation          vib                                       ]
            [array    byte                          data      count 'coding.numBytes'         ]
        ]
    ]
]

// LVAR: 0x00 - 0xBF text, 0xC0 - 0xC9 positive BCD, 0xD0 - 0xD9 negative BCD, 0xE0 - 0xEF binary number. The last digit
// is the number of bytes in the latter three.
[type MBusVariableLength
    [simple     uint 8           value                                                        ]
    [validation 'value < 0xCA || value > 0xCF' "reserved length"                              ]
    [validation 'value < 0xDA || value > 0xDF' "reserved length"                              ]
    [validation 'value < 0xF7'                 "reserved length"                              ]
    [virtual    MBusLargeNumber  largeNumber  'CAST(value, "MBusLargeNumber")'                ]
    [virtual    uint 8           shortNumBytes 'value < 0xC0 ? value : value & 0x0F'          ]
    [virtual    uint 8           numBytes     'largeNumber != null ? largeNumber.numBytes : shortNumBytes']
]

// Values of LVAR for binary numbers of 16 bytes and more
[enum uint 8 MBusLargeNumber(uint 8 numBytes)
    ['0xF0' BYTES_16 ['16']]
    ['0xF1' BYTES_20 ['20']]
    ['0xF2' BYTES_24 ['24']]
    ['0xF3' BYTES_28 ['28']]
    ['0xF4' BYTES_32 ['32']]
    ['0xF5' BYTES_48 ['48']]
    ['0xF6' BYTES_64 ['64']]
]

// DIFE, up to 10 of them
[type MBusDataInformationExtension
    [simple   bit                          extension                ]
    [simple   uint 1                       subUnit                  ]
    [simple   uint 2                       tariff                   ]
    [simple   uint 4                       storageNumber            ]
    [optional MBusDataInformationExtension next      'extension'    ]
]

// VIF
[discriminatedType MBusValueInformation
    [simple bit    extension]
    [simple uint 7 code     ]
    [typeSwitch code
        // The unit is given as text. Some meters transmit it right after VIF, others after the last VIFE. It is assumed
        // to be in front of VIFE if it consists of printable characters.
        ['0x7C' *PlainText(bit extension)
            [optional MBusPlainTextUnit             leadingText  '!extension || STATIC_CALL("startsWithText", readBuffer)']
            [optional MBusValueInformationExtension vife         'extension'          ]
            [optional MBusPlainTextUnit             trailingText 'leadingText == null']
        ]
        [*      *Standard(bit extension)
            [optional MBusValueInformationExtension vife         'extension'          ]
        ]
    ]
]

// VIFE, up to 10 of them. The first one is the actual VIF if VIF is 0xFB, 0xFD or 0xEF.
[type MBusValueInformationExtension
    [simple   bit                           extension                ]
    [simple   uint 7                        code                     ]
    [optional MBusValueInformationExtension next      'extension'    ]
]

[type MBusPlainTextUnit
    [implicit uint 8 textLength 'COUNT(text)'   ]
    [array    byte   text   count 'textLength'  ] // reversed, last character first
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Compact and format frames (EN 13757-3, annex on compact frames). Kamstrup meters send a full frame only from time to
// time and compact frames in between.
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[type MBusCompactFrame(uint 16 numBytes)                                                       byteOrder='LITTLE_ENDIAN'
    // Neither of them can be verified without the format, which was sent earlier
    [simple uint 16 formatSignature                       ] // CRC of all DIB and VIB
    [simple uint 16 fullFrameCrc                          ] // CRC of all records of corresponding full frame
    [array  byte    data            count 'numBytes - curPos'                                 ]
]

[type MBusFormatFrame(uint 16 numBytes)                                                        byteOrder='LITTLE_ENDIAN'
    [simple     uint 8  formatLength                                                          ]
    [implicit   uint 16 formatSignature 'STATIC_CALL("crc", format)'                          ]
    [array      byte    format          count 'numBytes - curPos'                             ]
    [validation 'formatSignature == STATIC_CALL("crc", format)' "signature of the format"     ]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Fixed data structure, removed from the current standard
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

[type MBusFixedData                                                                          byteOrder='LITTLE_ENDIAN'
    [simple uint 32 identificationNumber]
    [simple uint 8  accessNumber        ]
    [simple uint 8  status              ] // bit 0: counters are binary (otherwise BCD), bit 1: counters at fixed date
    [simple uint 2  mediumLow           ]
    [simple uint 6  unit1               ]
    [simple uint 2  mediumHigh          ]
    [simple uint 6  unit2               ]
    [simple uint 32 counter1            ]
    [simple uint 32 counter2            ]
]

////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
// Date and time
////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

// Type G (CP16), date
[type MBusDate
    [simple  uint 3 yearLow                                ]
    [simple  uint 5 day                                    ]
    [simple  uint 4 yearHigh                               ]
    [simple  uint 4 month                                  ]
    [virtual uint 8 year       '(yearHigh * 8) + yearLow'  ]
]

// Type F (CP32), date and time
[type MBusDateTime
    [simple  bit      invalid                              ]
    [simple  bit      reserved1                            ]
    [simple  uint 6   minute                               ]
    [simple  bit      summerTime                           ]
    [simple  uint 2   hundredYear                          ]
    [simple  uint 5   hour                                 ]
    [simple  MBusDate dateValue                             ]
]

// Type I (CP48), date and time including seconds
[type MBusDateTimeSeconds
    [simple  bit      leapYear                             ]
    [simple  bit      summerTime                           ]
    [simple  uint 6   second                               ]
    [simple  bit      invalid                              ]
    [simple  bit      deviationPositive                    ]
    [simple  uint 6   minute                               ]
    [simple  uint 3   dayOfWeek                            ]
    [simple  uint 5   hour                                 ]
    [simple  MBusDate dateValue                             ]
    [simple  uint 2   deviationHours                       ]
    [simple  uint 6   week                                 ]
]

// Type J (CP24), time
[type MBusTime
    [simple  uint 2   reserved1                            ]
    [simple  uint 6   second                               ]
    [simple  uint 2   reserved2                            ]
    [simple  uint 6   minute                               ]
    [simple  uint 3   reserved3                            ]
    [simple  uint 5   hour                                 ]
]
