package io.grpc.mgtiktest

/** استثناء وهمي باسم حزمة io.grpc: CloudCallMapper يتعرف على أخطاء السحابة باسم الصنف، ومكتبة gRPC ليست في مسار ترجمة الاختبارات. */
class FakeStatusException : RuntimeException()
