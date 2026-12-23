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

// Wired M-Bus link layer, EN 13757-2 (FT1.2 frames as of EN 60870-5-1).

[type MBusConstants
    // Default port of transparent M-Bus to TCP gateways, there is no registered one.
    [const uint 16 mbusTcpDefaultPort 10001]
]

[discriminatedType MBusFrame                                                                 byteOrder='LITTLE_ENDIAN'
    [discriminator uint 8 startByte                                                           ]
    [typeSwitch startByte
        ['0xE5' *Acknowledge
        ]
        ['0x10' *Short
            [simple   uint 8       control                                                    ]
            [simple   uint 8       address                                                    ]
            [checksum uint 8       crc         'STATIC_CALL("checksum", control, address)'    ]
            [const    uint 8       stopByte    0x16                                           ]
        ]
        // Long frame and control frame (length = 3, only CI without any data)
        ['0x68' *Long
            [implicit uint 8       frameLength      'userData.lengthInBytes + 2'                   ]
            [implicit uint 8       lengthCheck 'userData.lengthInBytes + 2'                   ]
            [validation            'frameLength == lengthCheck' "length fields do not match"       ]
            [const    uint 8       startByte2  0x68                                           ]
            [simple   uint 8       control                                                    ]
            [simple   uint 8       address                                                    ]
            [simple   MBusUserData('frameLength - 2') userData                                     ]
            [checksum uint 8       crc         'STATIC_CALL("checksum", control, address, userData)']
            [const    uint 8       stopByte    0x16                                           ]
        ]
    ]
]
